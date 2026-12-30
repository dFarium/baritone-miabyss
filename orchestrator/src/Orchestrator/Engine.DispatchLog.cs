using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using Microsoft.EntityFrameworkCore;
using Orchestrator.Db;

namespace Orchestrator;

/// <summary>
/// El registro de cada vuelta de reparto (docs/20-grabacion.md). Solo observa: rehace los candidatos con las mismas
/// reglas que <c>Choose</c> y no interviene en lo que se elige.
/// </summary>
public sealed partial class Engine
{
    private const string Heuristic = "cercano@1";

    /// <summary>Lo que el reparto vio y decidió; se rellena de paso y se interpreta al final.</summary>
    private sealed class Trace
    {
        public Project? Project;
        public Layer? Layer;
        /// <summary>Por qué quien está libre no recibe nada, cuando es igual para todos.</summary>
        public string? Reason;
        public Dictionary<SectorRef, string>? States;
        public readonly List<Round> Rounds = [];
        public readonly HashSet<SectorRef> Taken = [];
    }

    /// <summary>El turno de un worker libre: lo que ya estaba tomado al elegir y lo que salió.</summary>
    private sealed record Round(Idle Worker, SectorRef[] Taken, SectorRef? Chosen, string? Reason);

    /// <summary>
    /// En un punto de guardado: en PostgreSQL una sentencia que falla deja inservible la transacción entera, y el
    /// reparto tiene que confirmarse igual.
    /// </summary>
    private async Task Safely(OrchestratorContext db, Func<Task> work)
    {
        var transaction = db.Database.CurrentTransaction!;
        await transaction.CreateSavepointAsync("registro");
        try
        {
            await work();
        }
        catch (Exception e)
        {
            logger.LogWarning(e, "No se pudo registrar el reparto");
            db.ChangeTracker.Clear();
            await transaction.RollbackToSavepointAsync("registro");
        }
    }

    /// <summary>Añade una fila si la situación cambió, se asignó algo o se cerró una asignación.</summary>
    private async Task LogDispatch(OrchestratorContext db, IReadOnlyCollection<long> connected, Trace trace)
    {
        var project = trace.Project;
        var logs = db.DispatchLog.AsQueryable();
        if (project is not null) logs = logs.Where(d => d.ProjectId == project.Id);
        var last = await logs.OrderByDescending(d => d.Id).FirstOrDefaultAsync();
        // Sin proyecto activo se anota cómo acabó el último que se estaba registrando.
        if (project is null)
        {
            if (last is null || await FindProject(db, last.ProjectId) is not { } finished) return;
            project = finished;
        }
        var previous = last is null ? null : JsonNode.Parse(last.Body)!;

        var layer = trace.Layer ?? await db.Layers
            .Where(l => l.ProjectId == project.Id && (l.Status == "mining" || l.Status == "verifying"))
            .FirstOrDefaultAsync();
        var states = trace.States ?? (layer is null
            ? []
            : await db.Sectors.Where(s => s.LayerId == layer.Id).ToDictionaryAsync(s => new SectorRef(s.Ix, s.Iz), s => s.Status));
        var limit = (await Config(db, project)).ActiveWorkers;
        var workers = await db.Workers.OrderBy(w => w.Id).ToListAsync();
        var open = await db.Assignments.Where(a => a.Sector.Layer.ProjectId == project.Id && a.EndedAt == null)
            .Select(a => new { a.Id, a.WorkerId, a.Kind, a.Sector.Ix, a.Sector.Iz }).ToListAsync();

        var since = last?.CreatedAt ?? project.CreatedAt;
        var known = previous?["cerradas"]!.AsArray().Select(c => (long)c!["id"]!).ToHashSet() ?? [];
        var closed = (await db.Assignments
                .Where(a => a.Sector.Layer.ProjectId == project.Id && a.EndedAt != null && a.EndedAt >= since)
                .OrderBy(a => a.Id)
                .Select(a => new { a.Id, a.WorkerId, a.Kind, a.Sector.Ix, a.Sector.Iz, a.EndReason }).ToListAsync())
            .Where(a => !known.Contains(a.Id))
            .Select(a => new { id = a.Id, worker = a.WorkerId, tipo = a.Kind, sector = new[] { a.Ix, a.Iz }, fin = a.EndReason })
            .ToList();

        var reason = trace.Reason ?? (project.Status == "running" ? null : project.Status);
        var busy = open.Count;
        var decisions = new List<object>();
        foreach (var worker in workers.Where(w => connected.Contains(w.Id)))
        {
            var round = trace.Rounds.Find(r => r.Worker.Id == worker.Id);
            if (round is null && open.Any(a => a.WorkerId == worker.Id)) continue;
            var idle = round?.Worker ?? new Idle(worker.Id, worker.LastLayer,
                worker.LastIx is { } ix ? new SectorRef(ix, worker.LastIz!.Value) : null);
            var taken = round?.Taken ?? [.. trace.Taken];
            var why = round is not null
                ? round.Reason
                : reason
                  ?? (worker.DeadAt is not null ? "muerto"
                      : worker.State is "DEAD" or "WAITING_FOR_OPERATOR" or "ERROR" ? $"estado {worker.State}"
                      : layer is null ? "no hay piso abierto"
                      : busy >= limit ? "límite de activos"
                      : "sin turno");
            decisions.Add(Decision(worker.Id, idle, layer, states, taken, round?.Chosen, why));
        }

        var body = new JsonObject
        {
            ["proyecto"] = project.Id,
            ["estado"] = project.Status,
            ["motivo"] = reason,
            ["piso"] = layer is null ? null : JsonSerializer.SerializeToNode(new { numero = layer.Number, estado = layer.Status }),
            ["limite"] = limit,
            ["sectores"] = JsonSerializer.SerializeToNode(states.OrderBy(s => s.Key.Iz).ThenBy(s => s.Key.Ix)
                .Select(s => new { sector = new[] { s.Key.Ix, s.Key.Iz }, estado = s.Value })),
            ["workers"] = JsonSerializer.SerializeToNode(workers.Select(w => new
            {
                id = w.Id,
                nombre = w.Name,
                conectado = connected.Contains(w.Id),
                estado = w.State,
                muerto = w.DeadAt is not null,
                ultimo = w.LastIx is { } ix ? new[] { ix, w.LastIz!.Value } : null,
                ultimoPiso = w.LastLayer,
                asignacion = open.Where(a => a.WorkerId == w.Id)
                    .Select(a => new { id = a.Id, tipo = a.Kind, sector = new[] { a.Ix, a.Iz } }).FirstOrDefault(),
            })),
            ["decisiones"] = JsonSerializer.SerializeToNode(decisions),
        };
        var signature = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(body.ToJsonString())));
        if (closed.Count == 0 && signature == last?.Signature) return;

        var now = Now;
        body["k"] = "reparto";
        body["t"] = previous is null ? 0 : (long)previous["t"]! + 1;
        body["ms"] = now.ToUnixTimeMilliseconds();
        body["cerradas"] = JsonSerializer.SerializeToNode(closed);
        db.DispatchLog.Add(new DispatchEntry
        {
            ProjectId = project.Id, Signature = signature, Body = body.ToJsonString(), CreatedAt = now,
        });
        await db.SaveChangesAsync();
    }

    /// <summary>Todos los sectores como candidatos, con el formato de decisión de docs/20.</summary>
    private static object Decision(long worker, Idle idle, Layer? layer, Dictionary<SectorRef, string> states,
        SectorRef[] taken, SectorRef? chosen, string? reason)
    {
        var onFoot = layer is not null && idle.Layer == layer.Id;
        var reachable = onFoot ? Planner.Reachable(states, idle.Last!) : null;
        var last = idle.Last;
        var candidates = states
            .Select(s => (At: s.Key, State: s.Value,
                Distance: last is null ? 0L : (long)(s.Key.Ix - last.Ix) * (s.Key.Ix - last.Ix) + (long)(s.Key.Iz - last.Iz) * (s.Key.Iz - last.Iz)))
            .OrderBy(c => c.Distance).ThenBy(c => c.At.Iz).ThenBy(c => c.At.Ix)
            .ToList();
        var index = chosen is null ? -1 : candidates.FindIndex(c => c.At == chosen);
        return new
        {
            of = "sector",
            h = Heuristic,
            worker,
            desde = last is null ? null : new[] { last.Ix, last.Iz },
            en = new { arriba = !onFoot, repaso = layer?.Status == "verifying" },
            cand = candidates.Select(c =>
            {
                var discarded = taken.Contains(c.At) || c.State is "mining" or "verifying" ? "ocupado"
                    : c.State == "verified" ? "verificado"
                    : c.State == "mined" && layer?.Status != "verifying" ? "espera al repaso"
                    : reachable is not null && !reachable.Contains(c.At) ? "inalcanzable"
                    : null;
                var candidate = new Dictionary<string, object>
                {
                    ["sector"] = new[] { c.At.Ix, c.At.Iz }, ["estado"] = c.State, ["s"] = new[] { c.Distance, c.At.Iz, c.At.Ix },
                };
                if (discarded is not null) candidate["x"] = discarded;
                return candidate;
            }),
            a = index < 0 ? (int?)null : index,
            motivo = index < 0 ? reason ?? "sin sector libre y alcanzable" : null,
        };
    }
}
