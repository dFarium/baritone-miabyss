using System.Text.Json;
using Npgsql;
using Orchestrator.Db;

namespace Orchestrator;

public record Reply(string Status, string? Reason = null)
{
    public static readonly Reply Ok = new("ok");
    public static Reply Rejected(string reason) => new("rejected", reason);
}

public record Handled(Reply Reply, List<Notice> Notices);
public record Registration(long SessionId, WelcomeBody Welcome, List<Notice> PendingCommands);

public sealed partial class Engine
{
    private static readonly string[] StoneItems = ["minecraft:stone", "minecraft:cobblestone"];

    private static TaskAssignedBody MapTask(NpgsqlDataReader r, string kind, long projectId) => new(
        kind, projectId, r.GetInt32(0), new SectorRef(r.GetInt32(1), r.GetInt32(2)),
        new Box(new Position(r.GetInt32(3), r.GetInt32(4), r.GetInt32(5)), new Position(r.GetInt32(6), r.GetInt32(7), r.GetInt32(8))));

    private const string TaskColumns = "l.number, s.ix, s.iz, s.min_x, l.min_y, s.min_z, s.max_x, l.max_y, s.max_z";

    private sealed record OpenAssignment(long Id, int Generation, string Kind, long SectorId);

    /// <summary>
    /// Abre una sesión. La asignación que devuelve es la única que el worker puede seguir haciendo;
    /// si trae otra, o ninguna, debe soltar la suya.
    /// </summary>
    public async Task<Registration> Register(long workerId)
    {
        return await db.InTransaction(async tx =>
        {
            var project = await ActiveProject(tx, forUpdate: true);
            var session = (await tx.Scalar(
                "INSERT INTO worker_sessions (worker_id, connected_at) VALUES (@w, @now) RETURNING id",
                ("w", workerId), ("now", Now)))!.Value;
            await tx.Exec("UPDATE workers SET last_seen_at = @now WHERE id = @w", ("now", Now), ("w", workerId));

            CurrentAssignment? current = null;
            if (project is not null)
            {
                // Un plazo vencido no revive: se libera al confirmar la parada o al pasar el margen.
                var renewed = await tx.One(
                    """
                    UPDATE assignments SET lease_expires_at = greatest(lease_expires_at, @lease)
                    WHERE worker_id = @w AND ended_at IS NULL AND lease_expires_at > @now
                    RETURNING id, generation, kind, sector_id
                    """,
                    r => new OpenAssignment(r.GetInt64(0), r.GetInt32(1), r.GetString(2), r.GetInt64(3)),
                    ("lease", Now + options.Lease), ("w", workerId), ("now", Now));
                if (renewed is not null)
                {
                    var task = await tx.One(
                        $"SELECT {TaskColumns} FROM sectors s JOIN layers l ON l.id = s.layer_id WHERE s.id = @s AND l.project_id = @p",
                        r => MapTask(r, renewed.Kind, project.Id), ("s", renewed.SectorId), ("p", project.Id));
                    if (task is not null) current = new CurrentAssignment(renewed.Id, renewed.Generation, task);
                }
            }

            await tx.Exec("UPDATE commands SET sent_at = @now WHERE worker_id = @w AND acknowledged_at IS NULL AND superseded_at IS NULL",
                ("now", Now), ("w", workerId));
            var pending = await tx.Query(
                "SELECT id, kind, project_id FROM commands WHERE worker_id = @w AND acknowledged_at IS NULL AND superseded_at IS NULL ORDER BY id",
                r => CommandNotice(r.GetInt64(0), workerId, r.GetString(1), r.GetInt64(2)), ("w", workerId));
            var timings = new Timings(options.Heartbeat.TotalSeconds, options.SelfStop.TotalSeconds, options.Lease.TotalSeconds);
            var config = project is null ? null : await Config(tx, project);
            return new Registration(session, new WelcomeBody(workerId, session, timings, config, current), pending);
        });
    }

    public Task CloseSession(long sessionId) => db.InTransaction(async tx =>
    {
        await tx.Exec("UPDATE worker_sessions SET disconnected_at = @now WHERE id = @s", ("now", Now), ("s", sessionId));
        return await tx.Exec(
            """
            INSERT INTO events (project_id, worker_id, kind, created_at)
            SELECT (SELECT id FROM projects WHERE status IN ('running','paused')), worker_id, 'worker_disconnected', @now
            FROM worker_sessions WHERE id = @s
            """, ("now", Now), ("s", sessionId));
    });

    /// <summary>Aplica un mensaje una sola vez: un id repetido recibe la misma respuesta.</summary>
    public async Task<Handled> Handle(long workerId, long sessionId, Envelope message)
    {
        return await db.InTransaction(async tx =>
        {
            var notices = new List<Notice>();
            // Se reserva el id antes de aplicar: un duplicado simultáneo espera aquí a que termine el primero.
            var fresh = await tx.Exec(
                "INSERT INTO inbox (worker_id, message_id, status, received_at) VALUES (@w, @m, 'ok', @now) ON CONFLICT DO NOTHING",
                ("w", workerId), ("m", message.Id), ("now", Now)) == 1;
            if (!fresh)
            {
                var stored = await tx.One("SELECT status, reason FROM inbox WHERE worker_id = @w AND message_id = @m",
                    r => new Reply(r.GetString(0), r.IsDBNull(1) ? null : r.GetString(1)), ("w", workerId), ("m", message.Id));
                return new Handled(stored!, notices);
            }

            Reply reply;
            try
            {
                reply = message.Type switch
                {
                    "Heartbeat" => await Heartbeat(tx, workerId, message),
                    "TaskAcknowledged" => await Acknowledge(tx, workerId, message),
                    "TaskProgress" => await Progress(tx, workerId, message),
                    "TaskCompleted" => await Complete(tx, workerId, message),
                    "WorkerStateChanged" => await StateChanged(tx, workerId, sessionId, message),
                    "DepositMade" => await Deposit(tx, workerId, message, notices),
                    "WorkerStopped" => await Stopped(tx, workerId, message),
                    "CommandAcknowledged" => await CommandDone(tx, workerId, message),
                    _ => Reply.Rejected("unknown_type"),
                };
            }
            catch (JsonException)
            {
                reply = Reply.Rejected("invalid_message");
            }

            if (reply != Reply.Ok)
                await tx.Exec("UPDATE inbox SET status = @s, reason = @r WHERE worker_id = @w AND message_id = @m",
                    ("s", reply.Status), ("r", reply.Reason), ("w", workerId), ("m", message.Id));
            // Al final: quien necesita el proyecto lo bloquea antes que la fila del worker, igual que el reparto.
            await tx.Exec("UPDATE workers SET last_seen_at = @now WHERE id = @w", ("now", Now), ("w", workerId));
            return new Handled(reply, notices);
        });
    }

    // Condición de toda escritura sobre una asignación: sigue abierta, es de este worker y de esta generación.
    private const string Fence = "id = @a AND generation = @g AND worker_id = @w AND ended_at IS NULL";

    private static (string, object?)[] FenceArgs(long workerId, Envelope m, params (string, object?)[] more) =>
        [("a", m.Assignment), ("g", m.Generation), ("w", workerId), .. more];

    private static async Task<Reply> FenceFailure(Tx tx, long workerId, Envelope m) => Reply.Rejected(
        await tx.Scalar($"SELECT 1 FROM assignments WHERE {Fence}", FenceArgs(workerId, m)) is null
            ? "stale_assignment"
            : "lease_expired");

    private async Task<Reply> Heartbeat(Tx tx, long workerId, Envelope m)
    {
        Protocol.Read<HeartbeatBody>(m.Body);
        if (m.Assignment is null) return Reply.Ok;
        var renewed = await tx.Exec(
            $"""
            UPDATE assignments SET lease_expires_at = greatest(lease_expires_at, @lease)
            WHERE {Fence} AND lease_expires_at > @now
              AND NOT EXISTS (SELECT 1 FROM sectors s JOIN layers l ON l.id = s.layer_id JOIN projects p ON p.id = l.project_id
                              WHERE s.id = assignments.sector_id AND p.status = 'stopped')
            """,
            FenceArgs(workerId, m, ("lease", Now + options.Lease), ("now", Now)));
        if (renewed == 1) return Reply.Ok;
        var failure = await FenceFailure(tx, workerId, m);
        // Abierta y sin vencer: lo que la frena es que el proyecto está detenido.
        return failure.Reason == "lease_expired"
               && await tx.Scalar($"SELECT 1 FROM assignments WHERE {Fence} AND lease_expires_at > @now",
                   FenceArgs(workerId, m, ("now", Now))) is not null
            ? Reply.Rejected("project_stopped")
            : failure;
    }

    private async Task<Reply> Acknowledge(Tx tx, long workerId, Envelope m)
    {
        Protocol.Read<TaskAcknowledgedBody>(m.Body);
        var rows = await tx.Exec(
            $"UPDATE assignments SET acknowledged_at = coalesce(acknowledged_at, @now) WHERE {Fence} AND lease_expires_at > @now",
            FenceArgs(workerId, m, ("now", Now)));
        return rows == 1 ? Reply.Ok : await FenceFailure(tx, workerId, m);
    }

    private async Task<Reply> Progress(Tx tx, long workerId, Envelope m)
    {
        var body = Protocol.Read<TaskProgressBody>(m.Body);
        if (body.BlocksCleared < 0) return Reply.Rejected("invalid_message");

        // Se guarda como mucho una vez por plazo y por worker; lo intermedio se descarta porque es acumulado.
        var saved = await tx.Scalar(
            $"""
            UPDATE assignments SET blocks_cleared = greatest(blocks_cleared, @b)
            WHERE {Fence} AND lease_expires_at > @now
              AND EXISTS (SELECT 1 FROM workers WHERE id = @w AND (progress_saved_at IS NULL OR progress_saved_at <= @before))
            RETURNING sector_id
            """,
            FenceArgs(workerId, m, ("b", body.BlocksCleared), ("now", Now), ("before", Now - options.ProgressSave)));
        if (saved is null)
            return await tx.Scalar($"SELECT 1 FROM assignments WHERE {Fence} AND lease_expires_at > @now",
                FenceArgs(workerId, m, ("now", Now))) is null
                ? await FenceFailure(tx, workerId, m)
                : Reply.Ok;

        await tx.Exec("UPDATE sectors SET blocks_cleared = greatest(blocks_cleared, @b) WHERE id = @s AND generation = @g",
            ("b", body.BlocksCleared), ("s", saved), ("g", m.Generation));
        await tx.Exec("UPDATE workers SET progress_saved_at = @now WHERE id = @w", ("now", Now), ("w", workerId));
        await tx.Exec("INSERT INTO metric_samples (worker_id, assignment_id, blocks_cleared, sampled_at) VALUES (@w, @a, @b, @now)",
            ("w", workerId), ("a", m.Assignment), ("b", body.BlocksCleared), ("now", Now));
        return Reply.Ok;
    }

    private static Task<long?> ProjectOfAssignment(Tx tx, long? assignmentId) => tx.Scalar(
        "SELECT l.project_id FROM assignments a JOIN sectors s ON s.id = a.sector_id JOIN layers l ON l.id = s.layer_id WHERE a.id = @a",
        ("a", assignmentId));

    private sealed record Ended(long SectorId, string Kind);
    private sealed record Completed(long SectorId, string Kind, bool Recheck);

    private async Task<Reply> Complete(Tx tx, long workerId, Envelope m)
    {
        var body = Protocol.Read<TaskCompletedBody>(m.Body);
        if (body.BlocksCleared < 0) return Reply.Rejected("invalid_message");
        if (await ProjectOfAssignment(tx, m.Assignment) is not { } projectId) return Reply.Rejected("stale_assignment");
        await FindProject(tx, projectId, forUpdate: true);

        var kind = await tx.One("SELECT kind FROM assignments WHERE id = @a AND generation = @g AND worker_id = @w",
            r => r.GetString(0), FenceArgs(workerId, m));
        if (kind is null) return Reply.Rejected("stale_assignment");
        if (kind == "verify" && body.Clean is null) return Reply.Rejected("invalid_message");

        // Vale aunque el plazo haya vencido, mientras nadie más haya tomado el sector: o la asignación sigue
        // abierta, o venció y el sector sigue como lo dejó el vencimiento, sin generación nueva.
        var ended = await tx.One(
            """
            UPDATE assignments a SET ended_at = @now, end_reason = 'completed', blocks_cleared = greatest(a.blocks_cleared, @b)
            FROM sectors s
            WHERE s.id = a.sector_id AND a.id = @a AND a.generation = @g AND a.worker_id = @w AND s.generation = @g
              AND (a.ended_at IS NULL
                   OR (a.end_reason = 'expired' AND s.status = CASE a.kind WHEN 'mine' THEN 'pending' ELSE 'mined' END))
            RETURNING a.sector_id, a.kind, s.recheck
            """,
            r => new Completed(r.GetInt64(0), r.GetString(1), r.GetBoolean(2)),
            FenceArgs(workerId, m, ("now", Now), ("b", body.BlocksCleared)));
        if (ended is null) return Reply.Rejected("stale_assignment");

        var status = ended.Kind == "mine" ? "mined"
            : body.Clean != true ? "pending"
            : ended.Recheck ? "mined" : "verified";
        var rework = await tx.Scalar(
            """
            UPDATE sectors SET status = @s, blocks_cleared = greatest(blocks_cleared, @b),
                rework_count = rework_count + @r
            WHERE id = @id AND generation = @g RETURNING rework_count
            """,
            ("s", status), ("b", body.BlocksCleared), ("r", status == "pending" ? 1 : 0), ("id", ended.SectorId), ("g", m.Generation));
        if (status == "pending" && rework >= 3)
        {
            await AddEvent(tx, "repeated_rework", projectId, workerId, ended.SectorId);
            logger.LogWarning("El repaso del sector {Sector} ha fallado {Times} veces seguidas", ended.SectorId, rework);
        }
        if (status == "pending") await AddEvent(tx, "rework", projectId, workerId, ended.SectorId);
        if (ended.Kind == "mine")
        {
            // Muestra final con el sector entero, para que el ritmo cuente también lo hecho tras el último avance.
            await tx.Exec(
                """
                INSERT INTO metric_samples (worker_id, assignment_id, blocks_cleared, sampled_at)
                SELECT @w, @a, (s.max_x - s.min_x + 1) * (s.max_z - s.min_z + 1) * (l.max_y - l.min_y + 1), @now
                FROM sectors s JOIN layers l ON l.id = s.layer_id WHERE s.id = @s
                """,
                ("w", workerId), ("a", m.Assignment), ("s", ended.SectorId), ("now", Now));
            await RecheckNeighbours(tx, ended.SectorId);
        }
        await AdvanceLayers(tx, projectId);
        return Reply.Ok;
    }

    /// <summary>
    /// Excavar con el piso ya en repaso (un sector rehecho) puede soltar mineral en los vecinos:
    /// hay que mirarlos otra vez. Antes del repaso no hace nada.
    /// </summary>
    private static Task<int> RecheckNeighbours(Tx tx, long sectorId) => tx.Exec(
        """
        UPDATE sectors n SET recheck = true, status = CASE n.status WHEN 'verified' THEN 'mined' ELSE n.status END
        FROM sectors s JOIN layers l ON l.id = s.layer_id
        WHERE s.id = @id AND l.status = 'verifying' AND n.layer_id = s.layer_id AND n.id <> s.id
          AND abs(n.ix - s.ix) <= 1 AND abs(n.iz - s.iz) <= 1 AND n.status IN ('mined','verifying','verified')
        """, ("id", sectorId));

    private async Task<Reply> Stopped(Tx tx, long workerId, Envelope m)
    {
        Protocol.Read<WorkerStoppedBody>(m.Body);
        if (m.Assignment is null) return Reply.Ok;
        if (await ProjectOfAssignment(tx, m.Assignment) is not { } projectId) return Reply.Rejected("stale_assignment");
        await FindProject(tx, projectId, forUpdate: true);
        var ended = await tx.One(
            $"UPDATE assignments SET ended_at = @now, end_reason = 'stopped' WHERE {Fence} RETURNING sector_id, kind",
            r => new Ended(r.GetInt64(0), r.GetString(1)), FenceArgs(workerId, m, ("now", Now)));
        if (ended is null) return Reply.Rejected("stale_assignment");
        await ReleaseSector(tx, ended.SectorId, m.Generation!.Value, ended.Kind);
        return Reply.Ok;
    }

    private static async Task<Reply> StateChanged(Tx tx, long workerId, long sessionId, Envelope m)
    {
        var body = Protocol.Read<WorkerStateChangedBody>(m.Body);
        if (!WorkerStates.All.Contains(body.State)) return Reply.Rejected("invalid_message");
        // Un estado que llega tarde no pisa al más nuevo de la misma sesión.
        await tx.Exec(
            """
            UPDATE workers SET state = @s, state_session = @session, state_seq = @seq
            WHERE id = @w AND (state_session IS DISTINCT FROM @session OR state_seq < @seq)
            """,
            ("s", body.State), ("session", sessionId), ("seq", m.Seq), ("w", workerId));
        return Reply.Ok;
    }

    private async Task<Reply> Deposit(Tx tx, long workerId, Envelope m, List<Notice> notices)
    {
        var body = Protocol.Read<DepositMadeBody>(m.Body);
        if (body.Items.Any(i => i is null || string.IsNullOrWhiteSpace(i.Item) || i.Count is <= 0 or > 100_000))
            return Reply.Rejected("invalid_message");
        var project = await FindProject(tx, body.ProjectId, forUpdate: true);
        if (project is null) return Reply.Rejected("unknown_project");

        // Sin generación: lo entregado está en el cofre, sea cual sea la asignación.
        foreach (var item in body.Items)
            await tx.Exec(
                """
                INSERT INTO deposits (project_id, worker_id, message_id, item, count, is_stone, created_at)
                VALUES (@p, @w, @m, @i, @c, @stone, @now)
                """,
                ("p", project.Id), ("w", workerId), ("m", m.Id), ("i", item.Item), ("c", item.Count),
                ("stone", StoneItems.Contains(item.Item)), ("now", Now));

        if (!project.QuotaNotified && (await Config(tx, project)).QuotaReached)
        {
            await tx.Exec("UPDATE projects SET quota_reached_at = @now WHERE id = @p", ("now", Now), ("p", project.Id));
            await AddEvent(tx, "quota_reached", project.Id, workerId);
            notices.AddRange(await ConfigNotices(tx, project, "quota"));
        }
        return Reply.Ok;
    }

    private async Task<Reply> CommandDone(Tx tx, long workerId, Envelope m)
    {
        var body = Protocol.Read<CommandAcknowledgedBody>(m.Body);
        var rows = await tx.Exec(
            "UPDATE commands SET acknowledged_at = coalesce(acknowledged_at, @now) WHERE id = @c AND worker_id = @w",
            ("now", Now), ("c", body.CommandId), ("w", workerId));
        return rows == 1 ? Reply.Ok : Reply.Rejected("unknown_command");
    }
}
