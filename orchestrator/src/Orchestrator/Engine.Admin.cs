using System.Security.Cryptography;
using System.Text;
using Npgsql;
using Orchestrator.Db;

namespace Orchestrator;

public sealed partial class Engine
{
    public async Task<long> CreateProject(CreateProjectRequest request)
    {
        var errors = Planner.Validate(request);
        if (errors.Count > 0) throw new ApiException(400, [.. errors]);

        return await db.InTransaction(async tx =>
        {
            var box = request.Box;
            var id = (await tx.Scalar(
                """
                INSERT INTO projects (name, status, min_x, min_y, min_z, max_x, max_y, max_z, layer_height, sector_size, created_at)
                VALUES (@name, 'created', @x0, @y0, @z0, @x1, @y1, @z1, @height, @size, @now) RETURNING id
                """,
                ("name", request.Name), ("x0", box.Min.X), ("y0", box.Min.Y), ("z0", box.Min.Z),
                ("x1", box.Max.X), ("y1", box.Max.Y), ("z1", box.Max.Z),
                ("height", request.LayerHeight), ("size", request.SectorSize), ("now", Now)))!.Value;

            await InsertRevision(tx, id, 1, request.ActiveWorkers, request.MaxBlocksPerSecond, request.StoneQuota);

            foreach (var storage in request.Storage ?? [])
                await tx.Exec(
                    """
                    INSERT INTO storage_locations (project_id, category, chest_x, chest_y, chest_z, stand_x, stand_y, stand_z)
                    VALUES (@p, @c, @cx, @cy, @cz, @sx, @sy, @sz)
                    """,
                    ("p", id), ("c", storage.Category),
                    ("cx", storage.Chest.X), ("cy", storage.Chest.Y), ("cz", storage.Chest.Z),
                    ("sx", storage.Stand.X), ("sy", storage.Stand.Y), ("sz", storage.Stand.Z));

            var sectors = Planner.Sectors(box, request.SectorSize).ToList();
            foreach (var layer in Planner.Layers(box, request.LayerHeight))
            {
                var layerId = (await tx.Scalar(
                    "INSERT INTO layers (project_id, number, min_y, max_y, status) VALUES (@p, @n, @y0, @y1, @s) RETURNING id",
                    ("p", id), ("n", layer.Number), ("y0", layer.MinY), ("y1", layer.MaxY),
                    ("s", layer.Number == 0 ? "mining" : "locked")))!.Value;
                await tx.Exec(
                    """
                    INSERT INTO sectors (layer_id, ix, iz, min_x, min_z, max_x, max_z)
                    SELECT @layer, * FROM unnest(@ix, @iz, @x0, @z0, @x1, @z1)
                    """,
                    ("layer", layerId),
                    ("ix", sectors.Select(s => s.Ix).ToArray()), ("iz", sectors.Select(s => s.Iz).ToArray()),
                    ("x0", sectors.Select(s => s.MinX).ToArray()), ("z0", sectors.Select(s => s.MinZ).ToArray()),
                    ("x1", sectors.Select(s => s.MaxX).ToArray()), ("z1", sectors.Select(s => s.MaxZ).ToArray()));
            }
            return id;
        });
    }

    private Task InsertRevision(Tx tx, long projectId, int revision, int activeWorkers, double cadence, int quota) => tx.Exec(
        """
        INSERT INTO configuration_revisions (project_id, revision, active_workers, max_blocks_per_second, stone_quota, created_at)
        VALUES (@p, @r, @a, @c, @q, @now)
        """,
        ("p", projectId), ("r", revision), ("a", activeWorkers), ("c", cadence), ("q", quota), ("now", Now));

    /// <summary>action: start, pause, resume o stop.</summary>
    public async Task<List<Notice>> ChangeStatus(long projectId, string action)
    {
        var (from, to) = action switch
        {
            "start" => (new[] { "created" }, "running"),
            "pause" => (["running"], "paused"),
            "resume" => (["paused"], "running"),
            "stop" => (["created", "running", "paused"], "stopped"),
            _ => throw new ApiException(404, "acción desconocida"),
        };
        try
        {
            return await db.InTransaction(async tx =>
            {
                var project = await FindProject(tx, projectId, forUpdate: true)
                              ?? throw new ApiException(404, "no existe el proyecto");
                if (!from.Contains(project.Status))
                    throw new ApiException(409, $"no se puede hacer '{action}' con el proyecto en estado '{project.Status}'");
                await tx.Exec("UPDATE projects SET status = @s WHERE id = @p", ("s", to), ("p", projectId));
                await AddEvent(tx, "project_" + to, projectId);

                // Detener un proyecto que nunca arrancó no puede frenar a quienes trabajan en otro.
                if (action == "stop" && project.Status == "created") return [];

                // Una orden nueva deja sin efecto las que aún no se habían confirmado.
                await tx.Exec("UPDATE commands SET superseded_at = @now WHERE acknowledged_at IS NULL AND superseded_at IS NULL",
                    ("now", Now));
                if (action == "start")
                    return await ConfigNotices(tx, project with { Status = to }, "start");

                var commands = await tx.Query(
                    """
                    INSERT INTO commands (project_id, worker_id, kind, created_at, sent_at)
                    SELECT @p, id, @k, @now, @now FROM workers ORDER BY id RETURNING id, worker_id
                    """,
                    r => (Id: r.GetInt64(0), Worker: r.GetInt64(1)),
                    ("p", projectId), ("k", action), ("now", Now));
                return commands.Select(c => CommandNotice(c.Id, c.Worker, action, projectId)).ToList();
            });
        }
        catch (PostgresException e) when (e.SqlState == PostgresErrorCodes.UniqueViolation)
        {
            throw new ApiException(409, "ya hay otro proyecto en marcha o en pausa");
        }
    }

    private static Notice CommandNotice(long id, long workerId, string command, long projectId) =>
        new(workerId, $"cmd-{id}", "CommandIssued", new CommandIssuedBody(id, command, projectId));

    /// <summary>Órdenes sin confirmar que toca volver a enviar, con el mismo id.</summary>
    public async Task<List<Notice>> CommandsToResend(IReadOnlyCollection<long> connected)
    {
        if (connected.Count == 0) return [];
        // Saltando las filas tomadas, este reenvío nunca espera por nadie y no puede causar un interbloqueo.
        return await db.InTransaction(tx => tx.Query(
            """
            UPDATE commands SET sent_at = @now WHERE id IN (
                SELECT id FROM commands
                WHERE worker_id = ANY(@ids) AND acknowledged_at IS NULL AND superseded_at IS NULL AND sent_at <= @before
                FOR UPDATE SKIP LOCKED)
            RETURNING id, worker_id, kind, project_id
            """,
            r => CommandNotice(r.GetInt64(0), r.GetInt64(1), r.GetString(2), r.GetInt64(3)),
            ("now", Now), ("before", Now - options.CommandResend), ("ids", connected.ToArray())));
    }

    private async Task<List<Notice>> ConfigNotices(Tx tx, ProjectRow project, string cause)
    {
        // La configuración de un proyecto que no está en marcha ni en pausa no afecta a nadie.
        if (project.Status is not ("running" or "paused")) return [];
        var config = await Config(tx, project);
        var workers = await tx.Query("SELECT id FROM workers ORDER BY id", r => r.GetInt64(0));
        return workers
            .Select(w => new Notice(w, $"config-{project.Id}-{project.Revision}-{cause}", "ConfigurationChanged", config))
            .ToList();
    }

    public async Task<(ProjectConfig Config, List<Notice> Notices)> UpdateConfig(long projectId, UpdateConfigRequest request)
    {
        return await db.InTransaction(async tx =>
        {
            var project = await FindProject(tx, projectId, forUpdate: true)
                          ?? throw new ApiException(404, "no existe el proyecto");
            var old = await Config(tx, project);
            var active = request.ActiveWorkers ?? old.ActiveWorkers;
            var cadence = request.MaxBlocksPerSecond ?? old.MaxBlocksPerSecond;
            var quota = request.StoneQuota ?? old.StoneQuota;
            var errors = Planner.Validate(active, cadence, quota).ToArray();
            if (errors.Length > 0) throw new ApiException(400, errors);

            var revision = project.Revision + 1;
            await InsertRevision(tx, projectId, revision, active, cadence, quota);
            // Si la cuota sube por encima de lo depositado, se volverá a avisar al llenarse.
            var reached = old.StoneDeposited >= quota;
            await tx.Exec(
                "UPDATE projects SET revision = @r, quota_reached_at = CASE WHEN @reached THEN coalesce(quota_reached_at, @now) END WHERE id = @p",
                ("r", revision), ("reached", reached), ("now", Now), ("p", projectId));
            if (reached && !project.QuotaNotified) await AddEvent(tx, "quota_reached", projectId);

            project = project with { Revision = revision };
            var notices = await ConfigNotices(tx, project, "update");
            return (await Config(tx, project), notices);
        });
    }

    public async Task<ProjectView> GetProject(long projectId)
    {
        return await db.InTransaction(async tx =>
        {
            var project = await FindProject(tx, projectId) ?? throw new ApiException(404, "no existe el proyecto");
            var layers = await ReadLayers(tx, projectId);
            var alerts = await tx.Query(
                """
                SELECT e.kind, e.worker_id, l.number, s.ix, s.iz, e.created_at
                FROM events e LEFT JOIN sectors s ON s.id = e.sector_id LEFT JOIN layers l ON l.id = s.layer_id
                WHERE e.project_id = @p AND e.kind IN ('repeated_rework','quota_reached') ORDER BY e.id
                """,
                MapAlert,
                ("p", projectId));
            return new ProjectView(project.Id, project.Name, project.Status, await Config(tx, project), layers, alerts);
        });
    }

    private static async Task<List<LayerView>> ReadLayers(Tx tx, long projectId)
    {
        var sectors = await tx.Query(
            """
            SELECT l.number, s.ix, s.iz, s.status, s.generation, s.rework_count, s.blocks_cleared, a.worker_id
            FROM sectors s JOIN layers l ON l.id = s.layer_id
            LEFT JOIN assignments a ON a.sector_id = s.id AND a.ended_at IS NULL
            WHERE l.project_id = @p ORDER BY l.number, s.iz, s.ix
            """,
            r => (Layer: r.GetInt32(0), View: new SectorView(r.GetInt32(1), r.GetInt32(2), r.GetString(3), r.GetInt32(4),
                r.GetInt32(5), r.GetInt32(6), r.IsDBNull(7) ? null : r.GetInt64(7))),
            ("p", projectId));
        var byLayer = sectors.ToLookup(s => s.Layer, s => s.View);
        return await tx.Query(
            "SELECT number, min_y, max_y, status FROM layers WHERE project_id = @p ORDER BY number",
            r =>
            {
                var own = byLayer[r.GetInt32(0)].ToList();
                return new LayerView(r.GetInt32(0), r.GetInt32(1), r.GetInt32(2), r.GetString(3),
                    own.Count, own.Count(s => s.Status == "verified"), own);
            },
            ("p", projectId));
    }

    private static AlertView MapAlert(NpgsqlDataReader r) => new(r.GetString(0), r.IsDBNull(1) ? null : r.GetInt64(1),
        r.IsDBNull(2) ? null : r.GetInt32(2), r.IsDBNull(3) ? null : new SectorRef(r.GetInt32(3), r.GetInt32(4)),
        r.GetFieldValue<DateTimeOffset>(5));

    private static byte[] Hash(string token) => SHA256.HashData(Encoding.UTF8.GetBytes(token));

    public async Task<CreatedWorker> CreateWorker(string name)
    {
        if (string.IsNullOrWhiteSpace(name)) throw new ApiException(400, "name: falta el nombre");
        var token = Convert.ToHexString(RandomNumberGenerator.GetBytes(32));
        try
        {
            var id = await db.InTransaction(tx => tx.Scalar(
                "INSERT INTO workers (name, token_hash, created_at) VALUES (@n, @h, @now) RETURNING id",
                ("n", name), ("h", Hash(token)), ("now", Now)));
            return new CreatedWorker(id!.Value, name, token);
        }
        catch (PostgresException e) when (e.SqlState == PostgresErrorCodes.UniqueViolation)
        {
            throw new ApiException(409, "ya existe un worker con ese nombre");
        }
    }

    public Task<long?> Authenticate(string token) =>
        db.InTransaction(tx => tx.Scalar("SELECT id FROM workers WHERE token_hash = @h", ("h", Hash(token))));

    public Task<List<WorkerView>> ListWorkers(IReadOnlySet<long> connected) => db.InTransaction(tx => tx.Query(
        """
        SELECT w.id, w.name, w.state, w.last_seen_at, a.id FROM workers w
        LEFT JOIN assignments a ON a.worker_id = w.id AND a.ended_at IS NULL ORDER BY w.id
        """,
        r => new WorkerView(r.GetInt64(0), r.GetString(1), r.GetString(2), connected.Contains(r.GetInt64(0)),
            r.IsDBNull(3) ? null : r.GetFieldValue<DateTimeOffset>(3), r.IsDBNull(4) ? null : r.GetInt64(4))));
}
