using System.Text.Json;
using Microsoft.EntityFrameworkCore;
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

    /// <summary>
    /// Abre una sesión. La asignación que devuelve es la única que el worker puede seguir haciendo;
    /// si trae otra, o ninguna, debe soltar la suya.
    /// </summary>
    public async Task<Registration> Register(long workerId)
    {
        // Al volver a registrarse, lo que dijo la conexión anterior ya no es actual.
        statuses.TryRemove(workerId, out _);
        return await database.InTransaction(async db =>
        {
            var project = await LockActiveProject(db);
            var session = new WorkerSession { WorkerId = workerId, ConnectedAt = Now };
            db.WorkerSessions.Add(session);
            await db.SaveChangesAsync();
            await Seen(db, workerId);

            CurrentAssignment? current = null;
            if (project is not null)
            {
                // Un plazo vencido no revive: se libera al confirmar la parada o al pasar el margen.
                var now = Now;
                var lease = now + options.Lease;
                var renewed = await db.Assignments
                    .Where(a => a.WorkerId == workerId && a.EndedAt == null && a.LeaseExpiresAt > now)
                    .ExecuteUpdateAsync(s => s.SetProperty(a => a.LeaseExpiresAt,
                        a => a.LeaseExpiresAt > lease ? a.LeaseExpiresAt : lease));
                if (renewed == 1)
                    current = await CurrentTask(db, workerId, project.Id);
            }

            DateTimeOffset sent = Now;
            var unconfirmed = db.Commands.Where(c => c.WorkerId == workerId && c.AcknowledgedAt == null && c.SupersededAt == null);
            await unconfirmed.ExecuteUpdateAsync(s => s.SetProperty(c => c.SentAt, sent));
            var pending = (await unconfirmed.OrderBy(c => c.Id).ToListAsync())
                .Select(c => CommandNotice(c.Id, workerId, c.Kind, c.ProjectId)).ToList();
            var timings = new Timings(options.Heartbeat.TotalSeconds, options.SelfStop.TotalSeconds, options.Lease.TotalSeconds);
            var config = project is null ? null : await Config(db, project);
            return new Registration(session.Id, new WelcomeBody(workerId, session.Id, timings, config, current), pending);
        });
    }

    /// <summary>La asignación abierta del worker, si es del proyecto en marcha o en pausa.</summary>
    private static async Task<CurrentAssignment?> CurrentTask(OrchestratorContext db, long workerId, long projectId)
    {
        var t = await db.Assignments
            .Where(a => a.WorkerId == workerId && a.EndedAt == null && a.Sector.Layer.ProjectId == projectId)
            .Select(a => new
            {
                a.Id, a.Generation, a.Kind, a.Sector.Layer.Number, a.Sector.Ix, a.Sector.Iz,
                a.Sector.MinX, a.Sector.Layer.MinY, a.Sector.MinZ, a.Sector.MaxX, a.Sector.Layer.MaxY, a.Sector.MaxZ,
            })
            .FirstOrDefaultAsync();
        return t is null ? null : new CurrentAssignment(t.Id, t.Generation,
            new TaskAssignedBody(t.Kind, projectId, t.Number, new SectorRef(t.Ix, t.Iz),
                new Box(new Position(t.MinX, t.MinY, t.MinZ), new Position(t.MaxX, t.MaxY, t.MaxZ)),
                t.Number == Ramp.Layer ? true : null));
    }

    private Task<int> Seen(OrchestratorContext db, long workerId)
    {
        DateTimeOffset? now = Now;
        return db.Workers.Where(w => w.Id == workerId).ExecuteUpdateAsync(s => s.SetProperty(w => w.LastSeenAt, now));
    }

    public Task CloseSession(long sessionId) => database.InTransaction(async db =>
    {
        // Solo lo de esta sesión: la que la reemplazó puede haber informado ya.
        foreach (var stale in statuses.Where(s => s.Value.Session == sessionId))
            statuses.TryRemove(stale);
        DateTimeOffset? now = Now;
        await db.WorkerSessions.Where(s => s.Id == sessionId).ExecuteUpdateAsync(s => s.SetProperty(x => x.DisconnectedAt, now));
        var workerId = await db.WorkerSessions.Where(s => s.Id == sessionId).Select(s => (long?)s.WorkerId).FirstOrDefaultAsync();
        if (workerId is not null)
            await AddEvent(db, "worker_disconnected", await Active(db).Select(p => (long?)p.Id).FirstOrDefaultAsync(), workerId);
        return 0;
    });

    /// <summary>Aplica un mensaje una sola vez: un id repetido recibe la misma respuesta.</summary>
    public async Task<Handled> Handle(long workerId, long sessionId, Envelope message)
    {
        return await database.InTransaction(async db =>
        {
            var notices = new List<Notice>();
            var entry = db.Inbox.Where(i => i.WorkerId == workerId && i.MessageId == message.Id);
            // Se reserva el id antes de aplicar: un duplicado simultáneo espera aquí a que termine el primero.
            db.Inbox.Add(new InboxEntry { WorkerId = workerId, MessageId = message.Id, Status = "ok", ReceivedAt = Now });
            try
            {
                await db.SaveChangesAsync();
            }
            catch (DbUpdateException e) when (UniqueViolation(e)?.ConstraintName == "inbox_pkey")
            {
                // EF ya volvió a su punto de guardado: la transacción sigue viva.
                db.ChangeTracker.Clear();
                var stored = await entry.SingleAsync();
                return new Handled(new Reply(stored.Status, stored.Reason), notices);
            }

            Reply reply;
            try
            {
                reply = message.Type switch
                {
                    "Heartbeat" => await Heartbeat(db, workerId, sessionId, message),
                    "TaskAcknowledged" => await Acknowledge(db, workerId, message),
                    "TaskProgress" => await Progress(db, workerId, message),
                    "TaskCompleted" => await Complete(db, workerId, message),
                    "WorkerStateChanged" => await StateChanged(db, workerId, sessionId, message),
                    "DepositMade" => await RecordDeposit(db, workerId, message, notices),
                    "WorkerStopped" => await Stopped(db, workerId, message),
                    "CommandAcknowledged" => await CommandDone(db, workerId, message),
                    _ => Reply.Rejected("unknown_type"),
                };
            }
            catch (JsonException)
            {
                reply = Reply.Rejected("invalid_message");
            }

            if (reply != Reply.Ok)
                await entry.ExecuteUpdateAsync(s => s
                    .SetProperty(i => i.Status, reply.Status)
                    .SetProperty(i => i.Reason, reply.Reason));
            // Al final: quien necesita el proyecto lo toma antes que la fila del worker, igual que el reparto.
            await Seen(db, workerId);
            return new Handled(reply, notices);
        });
    }

    // Condición de toda escritura sobre una asignación: sigue abierta, es de este worker y de esta generación.
    private static IQueryable<Assignment> Fence(OrchestratorContext db, long workerId, Envelope m) => db.Assignments
        .Where(a => a.Id == m.Assignment && a.Generation == m.Generation && a.WorkerId == workerId && a.EndedAt == null);

    private static async Task<Reply> FenceFailure(OrchestratorContext db, long workerId, Envelope m) => Reply.Rejected(
        await Fence(db, workerId, m).AnyAsync() ? "lease_expired" : "stale_assignment");

    private async Task<Reply> Heartbeat(OrchestratorContext db, long workerId, long sessionId, Envelope m)
    {
        if (Protocol.Read<HeartbeatBody>(m.Body).Status is { } status)
        {
            if (!status.Valid) return Reply.Rejected("invalid_message");
            // Vale aunque después se rechace el plazo: es cómo está el jugador, no la asignación.
            statuses[workerId] = (sessionId, status);
        }
        if (m.Assignment is null) return Reply.Ok;
        var now = Now;
        var lease = now + options.Lease;
        var renewed = await Fence(db, workerId, m)
            .Where(a => a.LeaseExpiresAt > now && a.Sector.Layer.Project.Status != "stopped")
            .ExecuteUpdateAsync(s => s.SetProperty(a => a.LeaseExpiresAt,
                a => a.LeaseExpiresAt > lease ? a.LeaseExpiresAt : lease));
        if (renewed == 1) return Reply.Ok;
        var failure = await FenceFailure(db, workerId, m);
        // Abierta y sin vencer: lo que la frena es que el proyecto está detenido.
        return failure.Reason == "lease_expired" && await Fence(db, workerId, m).AnyAsync(a => a.LeaseExpiresAt > now)
            ? Reply.Rejected("project_stopped")
            : failure;
    }

    private async Task<Reply> Acknowledge(OrchestratorContext db, long workerId, Envelope m)
    {
        Protocol.Read<TaskAcknowledgedBody>(m.Body);
        var now = Now;
        DateTimeOffset? acknowledged = now;
        var rows = await Fence(db, workerId, m).Where(a => a.LeaseExpiresAt > now)
            .ExecuteUpdateAsync(s => s.SetProperty(a => a.AcknowledgedAt, a => a.AcknowledgedAt ?? acknowledged));
        return rows == 1 ? Reply.Ok : await FenceFailure(db, workerId, m);
    }

    private async Task<Reply> Progress(OrchestratorContext db, long workerId, Envelope m)
    {
        var body = Protocol.Read<TaskProgressBody>(m.Body);
        if (body.BlocksCleared < 0) return Reply.Rejected("invalid_message");

        // Se guarda como mucho una vez por plazo y por worker; lo intermedio se descarta porque es acumulado.
        var now = Now;
        var before = now - options.ProgressSave;
        var blocks = body.BlocksCleared;
        var saved = await Fence(db, workerId, m)
            .Where(a => a.LeaseExpiresAt > now
                        && db.Workers.Any(w => w.Id == workerId && (w.ProgressSavedAt == null || w.ProgressSavedAt <= before)))
            .ExecuteUpdateAsync(s => s.SetProperty(a => a.BlocksCleared, a => Math.Max(a.BlocksCleared, blocks)));
        if (saved == 0)
            return await Fence(db, workerId, m).AnyAsync(a => a.LeaseExpiresAt > now)
                ? Reply.Ok
                : await FenceFailure(db, workerId, m);

        var sectorId = await db.Assignments.Where(a => a.Id == m.Assignment).Select(a => a.SectorId).SingleAsync();
        await db.Sectors.Where(s => s.Id == sectorId && s.Generation == m.Generation)
            .ExecuteUpdateAsync(s => s.SetProperty(x => x.BlocksCleared, x => Math.Max(x.BlocksCleared, blocks)));
        DateTimeOffset? savedAt = now;
        await db.Workers.Where(w => w.Id == workerId).ExecuteUpdateAsync(s => s.SetProperty(w => w.ProgressSavedAt, savedAt));
        db.MetricSamples.Add(new MetricSample
        {
            WorkerId = workerId, AssignmentId = m.Assignment!.Value, BlocksCleared = blocks, SampledAt = now,
        });
        await db.SaveChangesAsync();
        return Reply.Ok;
    }

    private static Task<long?> ProjectOfAssignment(OrchestratorContext db, long? assignmentId) => db.Assignments
        .Where(a => a.Id == assignmentId).Select(a => (long?)a.Sector.Layer.ProjectId).FirstOrDefaultAsync();

    private async Task<Reply> Complete(OrchestratorContext db, long workerId, Envelope m)
    {
        var body = Protocol.Read<TaskCompletedBody>(m.Body);
        if (body.BlocksCleared < 0) return Reply.Rejected("invalid_message");
        if (await ProjectOfAssignment(db, m.Assignment) is not { } projectId) return Reply.Rejected("stale_assignment");
        await LockProject(db, projectId);

        var own = db.Assignments.Where(a => a.Id == m.Assignment && a.Generation == m.Generation && a.WorkerId == workerId);
        var kind = await own.Select(a => a.Kind).FirstOrDefaultAsync();
        if (kind is null) return Reply.Rejected("stale_assignment");
        if (kind == "verify" && body.Clean is null) return Reply.Rejected("invalid_message");

        // Vale aunque el plazo haya vencido, mientras nadie más haya tomado el sector: o la asignación sigue
        // abierta, o venció y el sector sigue como lo dejó el vencimiento, sin generación nueva.
        DateTimeOffset? now = Now;
        var blocks = body.BlocksCleared;
        var ended = await own
            .Where(a => a.Sector.Generation == m.Generation
                        && (a.EndedAt == null
                            || (a.EndReason == "expired" && a.Sector.Status == (a.Kind == "mine" ? "pending" : "mined"))))
            .ExecuteUpdateAsync(s => s
                .SetProperty(a => a.EndedAt, now)
                .SetProperty(a => a.EndReason, "completed")
                .SetProperty(a => a.BlocksCleared, a => Math.Max(a.BlocksCleared, blocks)));
        if (ended == 0) return Reply.Rejected("stale_assignment");

        var done = await own.Select(a => new { a.SectorId, a.Sector.Recheck }).SingleAsync();
        var status = kind == "mine" ? "mined"
            : body.Clean != true ? "pending"
            : done.Recheck ? "mined" : "verified";
        var failed = status == "pending" ? 1 : 0;
        var sector = db.Sectors.Where(s => s.Id == done.SectorId && s.Generation == m.Generation);
        await sector.ExecuteUpdateAsync(s => s
            .SetProperty(x => x.Status, status)
            .SetProperty(x => x.BlocksCleared, x => Math.Max(x.BlocksCleared, blocks))
            .SetProperty(x => x.ReworkCount, x => x.ReworkCount + failed));
        if (status == "pending")
        {
            var rework = await sector.Select(s => s.ReworkCount).SingleAsync();
            if (rework >= 3)
            {
                await AddEvent(db, "repeated_rework", projectId, workerId, done.SectorId);
                logger.LogWarning("El repaso del sector {Sector} ha fallado {Times} veces seguidas", done.SectorId, rework);
            }
            await AddEvent(db, "rework", projectId, workerId, done.SectorId);
        }
        if (kind == "mine")
        {
            // Muestra final con el sector entero, para que el ritmo cuente también lo hecho tras el último avance.
            var volume = await db.Sectors.Where(s => s.Id == done.SectorId)
                // En la rampa la caja solo envuelve el trazado: se despejan sus casillas, no la caja.
                .Select(s => s.Layer.Number == Ramp.Layer
                    ? (s.Layer.MaxY - s.Layer.MinY + 1 - (Ramp.Height - 1)) * Ramp.Height
                    : (s.MaxX - s.MinX + 1) * (s.MaxZ - s.MinZ + 1) * (s.Layer.MaxY - s.Layer.MinY + 1))
                .SingleAsync();
            db.MetricSamples.Add(new MetricSample
            {
                WorkerId = workerId, AssignmentId = m.Assignment!.Value, BlocksCleared = volume, SampledAt = Now,
            });
            await db.SaveChangesAsync();
            await RecheckNeighbours(db, done.SectorId);
        }
        await AdvanceLayers(db, projectId);
        return Reply.Ok;
    }

    /// <summary>
    /// Excavar con el piso ya en repaso (un sector rehecho) puede soltar mineral en los vecinos:
    /// hay que mirarlos otra vez. Antes del repaso no hace nada.
    /// </summary>
    private static async Task RecheckNeighbours(OrchestratorContext db, long sectorId)
    {
        var s = await db.Sectors.Where(x => x.Id == sectorId)
            .Select(x => new { x.LayerId, x.Ix, x.Iz, Layer = x.Layer.Status }).SingleAsync();
        if (s.Layer != "verifying") return;
        await db.Sectors
            .Where(n => n.LayerId == s.LayerId && n.Id != sectorId
                        && n.Ix >= s.Ix - 1 && n.Ix <= s.Ix + 1 && n.Iz >= s.Iz - 1 && n.Iz <= s.Iz + 1
                        && (n.Status == "mined" || n.Status == "verifying" || n.Status == "verified"))
            .ExecuteUpdateAsync(u => u
                .SetProperty(n => n.Recheck, true)
                .SetProperty(n => n.Status, n => n.Status == "verified" ? "mined" : n.Status));
    }

    private async Task<Reply> Stopped(OrchestratorContext db, long workerId, Envelope m)
    {
        var body = Protocol.Read<WorkerStoppedBody>(m.Body);
        var projectId = m.Assignment is null ? null : await ProjectOfAssignment(db, m.Assignment);
        if (projectId is not null) await LockProject(db, projectId.Value);
        // La muerte vale aunque la asignación ya no sea suya: se anota antes de mirarla.
        if (body.Reason == "dead")
            await MarkDead(db, workerId, projectId ?? (await LockActiveProject(db))?.Id);
        if (m.Assignment is null) return Reply.Ok;
        if (projectId is null) return Reply.Rejected("stale_assignment");
        DateTimeOffset? now = Now;
        var ended = await Fence(db, workerId, m)
            .ExecuteUpdateAsync(s => s.SetProperty(a => a.EndedAt, now).SetProperty(a => a.EndReason, "stopped"));
        if (ended == 0) return Reply.Rejected("stale_assignment");
        var released = await db.Assignments.Where(a => a.Id == m.Assignment).Select(a => new { a.SectorId, a.Kind }).SingleAsync();
        await ReleaseSector(db, released.SectorId, m.Generation!.Value, released.Kind);
        return Reply.Ok;
    }

    /// <summary>Una sola alerta por muerte; una reactivación que aún no llegó ya no vale.</summary>
    private async Task MarkDead(OrchestratorContext db, long workerId, long? projectId)
    {
        DateTimeOffset? now = Now;
        var marked = await db.Workers.Where(w => w.Id == workerId && w.DeadAt == null)
            .ExecuteUpdateAsync(s => s.SetProperty(w => w.DeadAt, now));
        if (marked == 0) return;
        await db.Commands.Where(c => c.WorkerId == workerId && c.Kind == "reactivate" && c.AcknowledgedAt == null)
            .ExecuteUpdateAsync(s => s.SetProperty(c => c.SupersededAt, now));
        await AddEvent(db, "worker_dead", projectId, workerId);
    }

    private async Task<Reply> StateChanged(OrchestratorContext db, long workerId, long sessionId, Envelope m)
    {
        var body = Protocol.Read<WorkerStateChangedBody>(m.Body);
        if (!WorkerStates.All.Contains(body.State) || body.Alert is not null && !WorkerAlerts.All.Contains(body.Alert))
            return Reply.Rejected("invalid_message");
        // Un estado que llega tarde no pisa al más nuevo de la misma sesión.
        long? session = sessionId;
        const string waiting = "WAITING_FOR_OPERATOR";
        // Solo se avisa al entrar en la espera, no cada vez que el worker repite el estado.
        var alreadyWaiting = body.State == waiting && await db.Workers.AnyAsync(w => w.Id == workerId && w.State == waiting);
        var changed = await db.Workers
            .Where(w => w.Id == workerId && (w.StateSession != sessionId || w.StateSeq < m.Seq))
            .ExecuteUpdateAsync(s => s
                .SetProperty(w => w.State, body.State)
                .SetProperty(w => w.StateSession, session)
                .SetProperty(w => w.StateSeq, m.Seq));
        if (changed == 1 && body.State == waiting && !alreadyWaiting
            && !(body.Alert is { } cause && WorkerAlerts.ExplainWaiting.Contains(cause))
            // La causa puede haber llegado antes, con el worker todavía de camino.
            && !await RecentCause(db, workerId))
            await AddEvent(db, waiting, await Active(db).Select(p => (long?)p.Id).FirstOrDefaultAsync(), workerId);
        if (body.Alert is { } alert)
        {
            // Atrapado tras morir se avisa una vez por muerte, aunque el juego se reinicie y lo repita.
            var repeated = alert == "dead_stranded" && await db.Events.AnyAsync(e => e.Kind == alert && e.WorkerId == workerId
                && db.Workers.Any(w => w.Id == workerId && e.CreatedAt >= w.DeadAt));
            if (!repeated)
                await AddEvent(db, alert, await Active(db).Select(p => (long?)p.Id).FirstOrDefaultAsync(), workerId);
        }
        return Reply.Ok;
    }

    private Task<bool> RecentCause(OrchestratorContext db, long workerId)
    {
        var since = Now - CauseWindow;
        return db.Events.AnyAsync(e => e.WorkerId == workerId && CauseKinds.Contains(e.Kind) && e.CreatedAt >= since);
    }

    private async Task<Reply> RecordDeposit(OrchestratorContext db, long workerId, Envelope m, List<Notice> notices)
    {
        var body = Protocol.Read<DepositMadeBody>(m.Body);
        if (body.Items.Any(i => i is null || string.IsNullOrWhiteSpace(i.Item) || i.Count is <= 0 or > 100_000))
            return Reply.Rejected("invalid_message");
        // Con el proyecto tomado, dos depósitos a la vez no avisan dos veces de la cuota.
        var project = await LockProject(db, body.ProjectId);
        if (project is null) return Reply.Rejected("unknown_project");

        // Sin generación: lo entregado está en el cofre, sea cual sea la asignación.
        db.Deposits.AddRange(body.Items.Select(item => new Deposit
        {
            ProjectId = project.Id, WorkerId = workerId, MessageId = m.Id, Item = item.Item, Count = item.Count,
            IsStone = StoneItems.Contains(item.Item), CreatedAt = Now,
        }));
        await db.SaveChangesAsync();

        var config = await Config(db, project);
        // Con una sola cuota recién llena ya cambia lo que minan los workers: se difunde sin esperar a la otra.
        bool Filled(string item, long deposited, int quota) =>
            deposited >= quota && deposited - body.Items.Where(i => i.Item == item).Sum(i => (long)i.Count) < quota;
        var stone = Filled("minecraft:stone", config.StoneDeposited, config.StoneQuota);
        var cobble = Filled("minecraft:cobblestone", config.CobbleDeposited, config.CobbleQuota);
        var both = project.QuotaReachedAt is null && config.QuotaReached;
        if (both)
        {
            DateTimeOffset? now = Now;
            await db.Projects.Where(p => p.Id == project.Id).ExecuteUpdateAsync(s => s.SetProperty(p => p.QuotaReachedAt, now));
            await AddEvent(db, "quota_reached", project.Id, workerId);
        }
        // El id lleva qué está lleno: con una misma revisión puede haber un aviso por cada cuota.
        if (stone || cobble || both)
            notices.AddRange(await ConfigNotices(db, project, $"quota-{(config.StoneReached ? 1 : 0)}{(config.CobbleReached ? 1 : 0)}"));
        return Reply.Ok;
    }

    private async Task<Reply> CommandDone(OrchestratorContext db, long workerId, Envelope m)
    {
        var body = Protocol.Read<CommandAcknowledgedBody>(m.Body);
        DateTimeOffset? now = Now;
        var rows = await db.Commands.Where(c => c.Id == body.CommandId && c.WorkerId == workerId)
            .ExecuteUpdateAsync(s => s.SetProperty(c => c.AcknowledgedAt, c => c.AcknowledgedAt ?? now));
        return rows == 1 ? Reply.Ok : Reply.Rejected("unknown_command");
    }
}
