using Npgsql;
using Microsoft.EntityFrameworkCore;
using Orchestrator.Db;

namespace Orchestrator;

public sealed partial class Engine
{
    private DateTimeOffset holdUntil;

    /// <summary>
    /// Al arrancar con asignaciones abiertas (un reinicio a mitad), no reparte durante un momento: así cada worker
    /// puede entregar lo que terminó antes de que su sector pase a otro.
    /// </summary>
    public async Task HoldIfInterrupted()
    {
        if (await database.InTransaction(db => db.Assignments.AnyAsync(a => a.EndedAt == null)))
            holdUntil = Now + options.RestartHold;
    }

    /// <summary>Reparte sectores libres del piso abierto entre los workers conectados que no tengan ninguno.</summary>
    public async Task<List<Notice>> Dispatch(IReadOnlyCollection<long> connected)
    {
        if (connected.Count == 0) return [];
        if (Now < holdUntil)
        {
            await LogHold(connected);
            return [];
        }
        return await database.InTransaction(async db =>
        {
            var trace = new Trace();
            var notices = await Distribute(db, connected, trace);
            await Safely(db, () => LogDispatch(db, connected, trace));
            return notices;
        });
    }

    /// <summary>La espera tras un reinicio también se anota; si falla, no pasa nada más.</summary>
    private async Task LogHold(IReadOnlyCollection<long> connected)
    {
        try
        {
            await database.InTransaction(async db =>
            {
                var trace = new Trace { Project = await LockActiveProject(db), Reason = "espera tras reinicio" };
                await LogDispatch(db, connected, trace);
                return true;
            });
        }
        catch (Exception e)
        {
            logger.LogWarning(e, "No se pudo registrar el reparto");
        }
    }

    private async Task<List<Notice>> Distribute(OrchestratorContext db, IReadOnlyCollection<long> connected, Trace trace)
    {
        var notices = new List<Notice>();
        // Lo primero: el máximo de workers activos y el piso abierto se miran con el proyecto ya tomado.
        var project = await LockActiveProject(db);
        trace.Project = project;
        if (project is not { Status: "running" })
        {
            trace.Reason = project?.Status ?? "sin proyecto en marcha";
            return notices;
        }

        var limit = (await Config(db, project)).ActiveWorkers;
        var busy = await db.Assignments.CountAsync(a => a.Sector.Layer.ProjectId == project.Id && a.EndedAt == null);

        var ids = connected.ToArray();
        var idle = (await db.Workers
                .Where(w => ids.Contains(w.Id)
                            && w.DeadAt == null && w.State != "DEAD" && w.State != "WAITING_FOR_OPERATOR" && w.State != "ERROR"
                            && !db.Assignments.Any(a => a.WorkerId == w.Id && a.EndedAt == null))
                .OrderBy(w => w.Id)
                .Select(w => new { w.Id, w.LastLayer, w.LastIx, w.LastIz })
                .ToListAsync())
            .Select(w => new Idle(w.Id, w.LastLayer, w.LastIx is { } ix ? new SectorRef(ix, w.LastIz!.Value) : null))
            .ToList();
        if (idle.Count == 0 || busy >= limit) return notices;

        var layer = await db.Layers
            .Where(l => l.ProjectId == project.Id && (l.Status == "mining" || l.Status == "verifying"))
            .FirstOrDefaultAsync();
        if (layer is null) return notices;
        // Se leen una vez: con la fila del proyecto tomada, nadie más cambia sus estados.
        var sectors = (await db.Sectors.Where(s => s.LayerId == layer.Id).ToListAsync())
            .ToDictionary(s => new SectorRef(s.Ix, s.Iz));
        // Repartir no cambia qué está excavado, así que este mapa vale para toda la vuelta.
        var states = sectors.ToDictionary(x => x.Key, x => x.Value.Status);
        (trace.Layer, trace.States) = (layer, states);

        foreach (var worker in idle)
        {
            if (busy >= limit) break;
            SectorRef[] taken = [.. trace.Taken];
            var sector = Choose(sectors, states, layer, worker);
            if (sector is null)
            {
                trace.Rounds.Add(new Round(worker, taken, null, null));
                continue; // este espera; otro puede llegar a lo que queda
            }
            var at = new SectorRef(sector.Ix, sector.Iz);
            sectors.Remove(at);
            trace.Taken.Add(at);
            if (await Assign(db, project.Id, layer, sector, worker.Id) is not { } notice)
            {
                trace.Rounds.Add(new Round(worker, taken, null, "otro lo tomó"));
                continue;
            }
            trace.Rounds.Add(new Round(worker, taken, at, null));
            notices.Add(notice);
            busy++;
        }
        return notices;
    }

    private sealed record Idle(long Id, long? Layer, SectorRef? Last);

    /// <summary>El libre y alcanzable más cercano al último del worker; los repasos solo existen con el piso en repaso.</summary>
    private static Sector? Choose(Dictionary<SectorRef, Sector> free, Dictionary<SectorRef, string> states,
        Layer layer, Idle worker)
    {
        // Quien no ha bajado a este piso está arriba y puede caer donde quiera.
        var reachable = worker.Layer == layer.Id ? Planner.Reachable(states, worker.Last!) : null;
        var last = worker.Last;
        return free
            .Where(s => s.Value.Status == "pending" || (s.Value.Status == "mined" && layer.Status == "verifying"))
            .Where(s => reachable is null || reachable.Contains(s.Key))
            .OrderBy(s => last is null ? 0 : Square(s.Key.Ix - last.Ix) + Square(s.Key.Iz - last.Iz))
            .ThenBy(s => s.Key.Iz).ThenBy(s => s.Key.Ix)
            .Select(s => s.Value)
            .FirstOrDefault();

        static long Square(long value) => value * value;
    }

    /// <returns>Nulo si el sector ya no está como se leyó: otro lo tomó.</returns>
    private async Task<Notice?> Assign(OrchestratorContext db, long projectId, Layer layer, Sector sector, long workerId)
    {
        var kind = sector.Status == "pending" ? "mine" : "verify";
        var generation = sector.Generation + 1;
        var status = kind == "mine" ? "mining" : "verifying";
        var taken = await db.Sectors
            .Where(s => s.Id == sector.Id && s.Generation == sector.Generation && s.Status == sector.Status)
            .ExecuteUpdateAsync(s => s
                .SetProperty(x => x.Status, status)
                .SetProperty(x => x.Generation, generation)
                .SetProperty(x => x.Recheck, false));
        if (taken == 0) return null;
        var assignment = new Assignment
        {
            SectorId = sector.Id, WorkerId = workerId, Generation = generation, Kind = kind,
            LeaseExpiresAt = Now + options.Lease, CreatedAt = Now,
        };
        db.Assignments.Add(assignment);
        await db.SaveChangesAsync();
        long? layerId = layer.Id;
        int? ix = sector.Ix, iz = sector.Iz;
        await db.Workers.Where(w => w.Id == workerId).ExecuteUpdateAsync(s => s
            .SetProperty(w => w.LastLayer, layerId)
            .SetProperty(w => w.LastIx, ix)
            .SetProperty(w => w.LastIz, iz));
        var body = new TaskAssignedBody(kind, projectId, layer.Number, new SectorRef(sector.Ix, sector.Iz),
            new Box(new Position(sector.MinX, layer.MinY, sector.MinZ), new Position(sector.MaxX, layer.MaxY, sector.MaxZ)),
            layer.Number == Ramp.Layer ? true : null);
        return new Notice(workerId, $"assign-{assignment.Id}", "TaskAssigned", body, assignment.Id, generation);
    }

    /// <summary>Libera los sectores cuyo plazo venció hace más que el margen y olvida los mensajes viejos.</summary>
    public async Task Sweep()
    {
        var limit = Now - options.Grace;
        var projects = await database.InTransaction(async db =>
        {
            var forget = Now - options.InboxRetention;
            await db.Inbox.Where(i => i.ReceivedAt < forget).ExecuteDeleteAsync();
            return await db.Assignments.Where(a => a.EndedAt == null && a.LeaseExpiresAt <= limit)
                .Select(a => a.Sector.Layer.ProjectId).Distinct().ToListAsync();
        });

        foreach (var projectId in projects)
            await database.InTransaction(async db =>
            {
                await LockProject(db, projectId);
                var due = await db.Assignments
                    .Where(a => a.Sector.Layer.ProjectId == projectId && a.EndedAt == null && a.LeaseExpiresAt <= limit)
                    .ToListAsync();
                var expired = 0;
                foreach (var a in due)
                {
                    // La condición se repite en el propio UPDATE: solo se libera lo que de verdad se cierra aquí.
                    DateTimeOffset? now = Now;
                    var closed = await db.Assignments
                        .Where(x => x.Id == a.Id && x.EndedAt == null && x.LeaseExpiresAt <= limit)
                        .ExecuteUpdateAsync(s => s.SetProperty(x => x.EndedAt, now).SetProperty(x => x.EndReason, "expired"));
                    if (closed == 0) continue;
                    expired++;
                    await ReleaseSector(db, a.SectorId, a.Generation, a.Kind);
                    await AddEvent(db, "lease_expired", projectId, a.WorkerId, a.SectorId);
                    logger.LogWarning("Plazo vencido del worker {Worker}: el sector {Sector} vuelve a repartirse", a.WorkerId, a.SectorId);
                }
                return expired;
            });
    }

    private static Task<int> ReleaseSector(OrchestratorContext db, long sectorId, int generation, string kind)
    {
        var status = kind == "mine" ? "pending" : "mined";
        return db.Sectors.Where(s => s.Id == sectorId && s.Generation == generation)
            .ExecuteUpdateAsync(s => s.SetProperty(x => x.Status, status));
    }

    /// <summary>Cierra fases y pisos. Hay que llamarlo con la fila del proyecto tomada.</summary>
    private async Task AdvanceLayers(OrchestratorContext db, long projectId)
    {
        await db.Layers
            .Where(l => l.ProjectId == projectId && l.Status == "mining"
                        && !db.Sectors.Any(s => s.LayerId == l.Id && (s.Status == "pending" || s.Status == "mining")))
            .ExecuteUpdateAsync(s => s.SetProperty(l => l.Status, "verifying"));
        var closed = await db.Layers
            .Where(l => l.ProjectId == projectId && l.Status == "verifying"
                        && !db.Sectors.Any(s => s.LayerId == l.Id && s.Status != "verified"))
            .ExecuteUpdateAsync(s => s.SetProperty(l => l.Status, "verified"));
        if (closed == 0) return;

        var next = await db.Layers.Where(l => l.ProjectId == projectId && l.Status == "locked")
            .OrderBy(l => l.Number).Select(l => (long?)l.Id).FirstOrDefaultAsync();
        if (next is not null)
            await db.Layers.Where(l => l.Id == next && l.Status == "locked")
                .ExecuteUpdateAsync(s => s.SetProperty(l => l.Status, "mining"));
        else
        {
            await db.Projects.Where(p => p.Id == projectId && (p.Status == "running" || p.Status == "paused"))
                .ExecuteUpdateAsync(s => s.SetProperty(p => p.Status, "completed"));
            await AddEvent(db, "project_completed", projectId);
        }
    }
}
