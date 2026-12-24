using Npgsql;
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
        if (await db.InTransaction(tx => tx.Scalar("SELECT 1 FROM assignments WHERE ended_at IS NULL LIMIT 1")) is not null)
            holdUntil = Now + options.RestartHold;
    }

    /// <summary>Reparte sectores libres del piso abierto entre los workers conectados que no tengan ninguno.</summary>
    public async Task<List<Notice>> Dispatch(IReadOnlyCollection<long> connected)
    {
        if (connected.Count == 0 || Now < holdUntil) return [];
        return await db.InTransaction(async tx =>
        {
            var notices = new List<Notice>();
            var project = await ActiveProject(tx, forUpdate: true);
            if (project is not { Status: "running" }) return notices;

            var limit = (await Config(tx, project)).ActiveWorkers;
            var busy = await tx.Scalar(
                """
                SELECT count(*) FROM assignments a JOIN sectors s ON s.id = a.sector_id JOIN layers l ON l.id = s.layer_id
                WHERE l.project_id = @p AND a.ended_at IS NULL
                """, ("p", project.Id)) ?? 0;

            var idle = await tx.Query(
                """
                SELECT w.id, w.last_layer, w.last_ix, w.last_iz FROM workers w
                WHERE w.id = ANY(@ids) AND w.state NOT IN ('DEAD','WAITING_FOR_OPERATOR','ERROR')
                  AND NOT EXISTS (SELECT 1 FROM assignments a WHERE a.worker_id = w.id AND a.ended_at IS NULL)
                ORDER BY w.id
                """,
                r => new Idle(r.GetInt64(0), r.IsDBNull(1) ? null : r.GetInt64(1),
                    r.IsDBNull(2) ? null : new SectorRef(r.GetInt32(2), r.GetInt32(3))),
                ("ids", connected.ToArray()));
            if (idle.Count == 0 || busy >= limit) return notices;

            var layer = await tx.One(
                "SELECT id, number, min_y, max_y, status FROM layers WHERE project_id = @p AND status IN ('mining','verifying')",
                r => new OpenLayer(r.GetInt64(0), r.GetInt32(1), r.GetInt32(2), r.GetInt32(3), r.GetString(4) == "verifying"),
                ("p", project.Id));
            if (layer is null) return notices;
            // Se leen una vez: con la fila del proyecto tomada, nadie más cambia sus estados.
            var sectors = (await tx.Query(
                    "SELECT id, ix, iz, min_x, min_z, max_x, max_z, status, generation FROM sectors WHERE layer_id = @l",
                    r => new SectorRow(r.GetInt64(0), new SectorRef(r.GetInt32(1), r.GetInt32(2)), r.GetInt32(3), r.GetInt32(4),
                        r.GetInt32(5), r.GetInt32(6), r.GetString(7), r.GetInt32(8)),
                    ("l", layer.Id)))
                .ToDictionary(x => x.Ref);
            // Repartir no cambia qué está excavado, así que este mapa vale para toda la vuelta.
            var states = sectors.ToDictionary(x => x.Key, x => x.Value.Status);

            foreach (var worker in idle)
            {
                if (busy >= limit) break;
                var sector = Choose(sectors, states, layer, worker);
                if (sector is null) continue; // este espera; otro puede llegar a lo que queda
                notices.Add(await Assign(tx, project.Id, layer, sector, worker.Id));
                sectors.Remove(sector.Ref);
                busy++;
            }
            return notices;
        });
    }

    private sealed record Idle(long Id, long? Layer, SectorRef? Last);
    private sealed record OpenLayer(long Id, int Number, int MinY, int MaxY, bool Verifying);
    private sealed record SectorRow(long Id, SectorRef Ref, int MinX, int MinZ, int MaxX, int MaxZ, string Status, int Generation);

    /// <summary>El libre y alcanzable más cercano al último del worker; los repasos solo existen con el piso en repaso.</summary>
    private static SectorRow? Choose(Dictionary<SectorRef, SectorRow> free, Dictionary<SectorRef, string> states,
        OpenLayer layer, Idle worker)
    {
        // Quien no ha bajado a este piso está arriba y puede caer donde quiera.
        var reachable = worker.Layer == layer.Id ? Planner.Reachable(states, worker.Last!) : null;
        var last = worker.Last;
        return free.Values
            .Where(s => s.Status == "pending" || (s.Status == "mined" && layer.Verifying))
            .Where(s => reachable is null || reachable.Contains(s.Ref))
            .OrderBy(s => last is null ? 0 : Square(s.Ref.Ix - last.Ix) + Square(s.Ref.Iz - last.Iz))
            .ThenBy(s => s.Ref.Iz).ThenBy(s => s.Ref.Ix)
            .FirstOrDefault();

        static long Square(long value) => value * value;
    }

    private async Task<Notice> Assign(Tx tx, long projectId, OpenLayer layer, SectorRow sector, long workerId)
    {
        var kind = sector.Status == "pending" ? "mine" : "verify";
        var generation = sector.Generation + 1;
        await tx.Exec("UPDATE sectors SET status = @s, generation = @g, recheck = false WHERE id = @id",
            ("s", kind == "mine" ? "mining" : "verifying"), ("g", generation), ("id", sector.Id));
        var assignment = (await tx.Scalar(
            """
            INSERT INTO assignments (sector_id, worker_id, generation, kind, lease_expires_at, created_at)
            VALUES (@s, @w, @g, @k, @lease, @now) RETURNING id
            """,
            ("s", sector.Id), ("w", workerId), ("g", generation), ("k", kind),
            ("lease", Now + options.Lease), ("now", Now)))!.Value;
        await tx.Exec("UPDATE workers SET last_layer = @l, last_ix = @ix, last_iz = @iz WHERE id = @w",
            ("l", layer.Id), ("ix", sector.Ref.Ix), ("iz", sector.Ref.Iz), ("w", workerId));
        var body = new TaskAssignedBody(kind, projectId, layer.Number, sector.Ref,
            new Box(new Position(sector.MinX, layer.MinY, sector.MinZ), new Position(sector.MaxX, layer.MaxY, sector.MaxZ)));
        return new Notice(workerId, $"assign-{assignment}", "TaskAssigned", body, assignment, generation);
    }

    /// <summary>Libera los sectores cuyo plazo venció hace más que el margen y olvida los mensajes viejos.</summary>
    public async Task Sweep()
    {
        var limit = Now - options.Grace;
        var projects = await db.InTransaction(async tx =>
        {
            await tx.Exec("DELETE FROM inbox WHERE received_at < @t", ("t", Now - options.InboxRetention));
            return await tx.Query(
                """
                SELECT DISTINCT l.project_id FROM assignments a
                JOIN sectors s ON s.id = a.sector_id JOIN layers l ON l.id = s.layer_id
                WHERE a.ended_at IS NULL AND a.lease_expires_at <= @t
                """,
                r => r.GetInt64(0), ("t", limit));
        });

        foreach (var projectId in projects)
            await db.InTransaction(async tx =>
            {
                await FindProject(tx, projectId, forUpdate: true);
                var expired = await tx.Query(
                    """
                    UPDATE assignments a SET ended_at = @now, end_reason = 'expired'
                    FROM sectors s, layers l
                    WHERE s.id = a.sector_id AND l.id = s.layer_id AND l.project_id = @p
                      AND a.ended_at IS NULL AND a.lease_expires_at <= @t
                    RETURNING a.sector_id, a.generation, a.kind, a.worker_id
                    """,
                    r => (Sector: r.GetInt64(0), Generation: r.GetInt32(1), Kind: r.GetString(2), Worker: r.GetInt64(3)),
                    ("now", Now), ("p", projectId), ("t", limit));
                foreach (var a in expired)
                {
                    await ReleaseSector(tx, a.Sector, a.Generation, a.Kind);
                    await AddEvent(tx, "lease_expired", projectId, a.Worker, a.Sector);
                    logger.LogWarning("Plazo vencido del worker {Worker}: el sector {Sector} vuelve a repartirse", a.Worker, a.Sector);
                }
                return expired.Count;
            });
    }

    private static Task<int> ReleaseSector(Tx tx, long sectorId, int generation, string kind) => tx.Exec(
        "UPDATE sectors SET status = @s WHERE id = @id AND generation = @g",
        ("s", kind == "mine" ? "pending" : "mined"), ("id", sectorId), ("g", generation));

    /// <summary>Cierra fases y pisos. Hay que llamarlo con la fila del proyecto bloqueada.</summary>
    private async Task AdvanceLayers(Tx tx, long projectId)
    {
        await tx.Exec(
            """
            UPDATE layers l SET status = 'verifying' WHERE l.project_id = @p AND l.status = 'mining'
              AND NOT EXISTS (SELECT 1 FROM sectors s WHERE s.layer_id = l.id AND s.status IN ('pending','mining'))
            """, ("p", projectId));
        var closed = await tx.Exec(
            """
            UPDATE layers l SET status = 'verified' WHERE l.project_id = @p AND l.status = 'verifying'
              AND NOT EXISTS (SELECT 1 FROM sectors s WHERE s.layer_id = l.id AND s.status <> 'verified')
            """, ("p", projectId));
        if (closed == 0) return;

        var opened = await tx.Exec(
            """
            UPDATE layers SET status = 'mining' WHERE project_id = @p
              AND number = (SELECT min(number) FROM layers WHERE project_id = @p AND status = 'locked')
            """, ("p", projectId));
        if (opened == 0)
        {
            await tx.Exec("UPDATE projects SET status = 'completed' WHERE id = @p AND status IN ('running','paused')", ("p", projectId));
            await AddEvent(tx, "project_completed", projectId);
        }
    }
}
