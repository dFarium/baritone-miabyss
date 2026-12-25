using System.Security.Cryptography;
using System.Text;
using Microsoft.EntityFrameworkCore;
using Orchestrator.Db;

namespace Orchestrator;

public sealed partial class Engine
{
    public async Task<long> CreateProject(CreateProjectRequest request)
    {
        var errors = Planner.Validate(request);
        if (errors.Count > 0) throw new ApiException(400, [.. errors]);

        return await database.InTransaction(async db =>
        {
            var server = request.Server is { } address ? await RequireServer(db, address) : null;
            var box = request.Box;
            var project = new Project
            {
                Name = request.Name, Status = "created",
                MinX = box.Min.X, MinY = box.Min.Y, MinZ = box.Min.Z, MaxX = box.Max.X, MaxY = box.Max.Y, MaxZ = box.Max.Z,
                LayerHeight = request.LayerHeight, SectorSize = request.SectorSize, CreatedAt = Now,
                RepairWalls = request.RepairWalls, RampSide = request.Ramp?.Side, Server = server,
            };
            db.Projects.Add(project);
            await db.SaveChangesAsync();

            AddRevision(db, project.Id, 1, request.ActiveWorkers, request.MaxBlocksPerSecond, request.StoneQuota, request.CobbleQuota);

            db.StorageLocations.AddRange(StorageRows(project.Id, request.Storage ?? []));
            db.ProjectOpenings.AddRange(OpeningRows(project.Id, request.Openings ?? []));

            var ramp = request.Ramp is { } r ? Ramp.Plan(box, r.Side) : null;
            if (ramp is not null)
            {
                // Un piso previo con un solo sector: así valen los plazos, el repaso y «completo antes de bajar».
                var bounds = Ramp.Bounds(ramp);
                var before = new Layer
                {
                    ProjectId = project.Id, Number = Ramp.Layer, MinY = bounds.Min.Y, MaxY = bounds.Max.Y, Status = "mining",
                };
                db.Layers.Add(before);
                db.Sectors.Add(new Sector
                {
                    Layer = before, Ix = 0, Iz = 0, MinX = bounds.Min.X, MinZ = bounds.Min.Z, MaxX = bounds.Max.X, MaxZ = bounds.Max.Z,
                });
            }

            var sectors = Planner.Sectors(box, request.SectorSize).ToList();
            foreach (var plan in Planner.Layers(box, request.LayerHeight))
            {
                var layer = new Layer
                {
                    ProjectId = project.Id, Number = plan.Number, MinY = plan.MinY, MaxY = plan.MaxY,
                    Status = plan.Number == 0 && ramp is null ? "mining" : "locked",
                };
                db.Layers.Add(layer);
                db.Sectors.AddRange(sectors.Select(s => new Sector
                {
                    Layer = layer, Ix = s.Ix, Iz = s.Iz, MinX = s.MinX, MinZ = s.MinZ, MaxX = s.MaxX, MaxZ = s.MaxZ,
                }));
            }
            await db.SaveChangesAsync();
            return project.Id;
        });
    }

    private static IEnumerable<StorageEntry> StorageRows(long projectId, IReadOnlyList<StorageLocation> sites) =>
        sites.Select(s => new StorageEntry
        {
            ProjectId = projectId, Category = s.Category,
            ChestX = s.Chest.X, ChestY = s.Chest.Y, ChestZ = s.Chest.Z,
            StandX = s.Stand.X, StandY = s.Stand.Y, StandZ = s.Stand.Z,
        });

    private static IEnumerable<ProjectOpening> OpeningRows(long projectId, IReadOnlyList<Box> openings) =>
        openings.Select(o => new ProjectOpening
        {
            ProjectId = projectId, MinX = o.Min.X, MinY = o.Min.Y, MinZ = o.Min.Z, MaxX = o.Max.X, MaxY = o.Max.Y, MaxZ = o.Max.Z,
        });

    /// <summary>
    /// La dirección normalizada, si está en la lista. Deja tomada su fila hasta el final de la transacción: así no se
    /// borra entre que se comprueba y se guarda en el proyecto.
    /// </summary>
    private static async Task<string> RequireServer(OrchestratorContext db, string address)
    {
        var server = Servers.Normalize(address) ?? throw new ApiException(400, "server: se espera host o host:puerto");
        if (server != Servers.Local && await db.AllowedServers.Where(s => s.Address == server)
                .ExecuteUpdateAsync(s => s.SetProperty(x => x.Address, server)) == 0)
            throw new ApiException(400, $"server: '{server}' no está en la lista de servidores permitidos");
        return server;
    }

    public Task<List<string>> ListServers() => database.InTransaction(ReadServers);

    private static async Task<List<string>> ReadServers(OrchestratorContext db) =>
        [Servers.Local, .. await db.AllowedServers.OrderBy(s => s.Address).Select(s => s.Address).ToListAsync()];

    public async Task<List<string>> AddServer(string address)
    {
        var server = Servers.Normalize(address) ?? throw new ApiException(400, "address: se espera host o host:puerto");
        if (server == Servers.Local) throw new ApiException(409, "ese servidor ya está en la lista");
        try
        {
            return await database.InTransaction(async db =>
            {
                db.AllowedServers.Add(new AllowedServer { Address = server });
                await db.SaveChangesAsync();
                return await ReadServers(db);
            });
        }
        catch (Exception e) when (UniqueViolation(e) is not null)
        {
            throw new ApiException(409, "ese servidor ya está en la lista");
        }
    }

    public async Task<List<string>> RemoveServer(string address)
    {
        var server = Servers.Normalize(address) ?? throw new ApiException(404, "ese servidor no está en la lista");
        if (server == Servers.Local) throw new ApiException(409, $"{Servers.Local} no se puede quitar");
        return await database.InTransaction(async db =>
        {
            // Primero se borra: espera a quien lo esté asignando a un proyecto y la consulta siguiente ya lo ve.
            if (await db.AllowedServers.Where(s => s.Address == server).ExecuteDeleteAsync() == 0)
                throw new ApiException(404, "ese servidor no está en la lista");
            // Los terminados tampoco cuentan: no se pueden detener ni volver a iniciar.
            if (await db.Projects.AnyAsync(p => p.Server == server && p.Status != "stopped" && p.Status != "completed"))
                throw new ApiException(409, "lo usa un proyecto sin terminar");
            return await ReadServers(db);
        });
    }

    private void AddRevision(OrchestratorContext db, long projectId, int revision, int activeWorkers, double cadence, int stoneQuota,
        int cobbleQuota) =>
        db.ConfigurationRevisions.Add(new ConfigurationRevision
        {
            ProjectId = projectId, Revision = revision, ActiveWorkers = activeWorkers, MaxBlocksPerSecond = cadence,
            StoneQuota = stoneQuota, CobbleQuota = cobbleQuota, CreatedAt = Now,
        });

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
            return await database.InTransaction(async db =>
            {
                var project = await LockProject(db, projectId) ?? throw new ApiException(404, "no existe el proyecto");
                if (!from.Contains(project.Status))
                    throw new ApiException(409, $"no se puede hacer '{action}' con el proyecto en estado '{project.Status}'");
                await db.Projects.Where(p => p.Id == projectId).ExecuteUpdateAsync(s => s.SetProperty(p => p.Status, to));
                await AddEvent(db, "project_" + to, projectId);

                // Detener un proyecto que nunca arrancó no puede frenar a quienes trabajan en otro.
                if (action == "stop" && project.Status == "created") return [];

                // Una orden nueva deja sin efecto las que aún no se habían confirmado.
                DateTimeOffset? now = Now;
                // La reactivación es de un worker, no del proyecto: sigue en pie.
                await db.Commands.Where(c => c.AcknowledgedAt == null && c.SupersededAt == null && c.Kind != "reactivate")
                    .ExecuteUpdateAsync(s => s.SetProperty(c => c.SupersededAt, now));
                if (action == "start")
                {
                    project.Status = to;
                    return await ConfigNotices(db, project, "start");
                }

                var commands = (await db.Workers.OrderBy(w => w.Id).Select(w => w.Id).ToListAsync())
                    .Select(w => new Command { ProjectId = projectId, WorkerId = w, Kind = action, CreatedAt = Now, SentAt = Now })
                    .ToList();
                db.Commands.AddRange(commands);
                await db.SaveChangesAsync();
                var notices = commands.Select(c => CommandNotice(c.Id, c.WorkerId, action, projectId)).ToList();
                // Con la configuración los workers saben que la pausa es del proyecto y van a esperar al cuarto seguro.
                if (action != "stop")
                {
                    project.Status = to;
                    notices.AddRange(await ConfigNotices(db, project, $"{action}-{Now.UtcTicks}"));
                }
                return notices;
            });
        }
        catch (Exception e) when (UniqueViolation(e) is not null)
        {
            throw new ApiException(409, "ya hay otro proyecto en marcha o en pausa");
        }
    }

    /// <summary>El usuario devuelve al trabajo a un worker que murió.</summary>
    public async Task<List<Notice>> Reactivate(long workerId)
    {
        return await database.InTransaction(async db =>
        {
            var project = await LockActiveProject(db) ?? await db.Projects.OrderByDescending(p => p.Id).FirstOrDefaultAsync();
            var revived = await db.Workers.Where(w => w.Id == workerId && w.DeadAt != null)
                .ExecuteUpdateAsync(s => s.SetProperty(w => w.DeadAt, (DateTimeOffset?)null));
            if (revived == 0)
                throw await db.Workers.AnyAsync(w => w.Id == workerId)
                    ? new ApiException(409, "el worker no está detenido por una muerte")
                    : new ApiException(404, "no existe el worker");
            await AddEvent(db, "worker_reactivated", project?.Id, workerId);
            // Sin ningún proyecto no hay orden que mandar; solo puede pasar si nunca trabajó.
            if (project is null) return new List<Notice>();
            var command = new Command { ProjectId = project.Id, WorkerId = workerId, Kind = "reactivate", CreatedAt = Now, SentAt = Now };
            db.Commands.Add(command);
            await db.SaveChangesAsync();
            return [CommandNotice(command.Id, workerId, command.Kind, project.Id)];
        });
    }

    private static Notice CommandNotice(long id, long workerId, string command, long projectId) =>
        new(workerId, $"cmd-{id}", "CommandIssued", new CommandIssuedBody(id, command, projectId));

    /// <summary>Órdenes sin confirmar que toca volver a enviar, con el mismo id.</summary>
    public async Task<List<Notice>> CommandsToResend(IReadOnlyCollection<long> connected)
    {
        if (connected.Count == 0) return [];
        var now = Now;
        var before = now - options.CommandResend;
        var ids = connected.ToArray();
        await using var db = await database.CreateDbContextAsync();
        var due = await db.Commands
            .Where(c => ids.Contains(c.WorkerId) && c.AcknowledgedAt == null && c.SupersededAt == null && c.SentAt <= before)
            .OrderBy(c => c.Id).ToListAsync();

        var notices = new List<Notice>();
        foreach (var command in due)
        {
            // Cada orden en su propia transacción: nunca se retiene más de una fila, así que no hay interbloqueo.
            // Si otro la confirmó, la anuló o la reenvió entretanto, el UPDATE no toca nada y no se manda.
            var taken = await db.Commands
                .Where(c => c.Id == command.Id && c.SentAt == command.SentAt && c.AcknowledgedAt == null && c.SupersededAt == null)
                .ExecuteUpdateAsync(s => s.SetProperty(c => c.SentAt, now));
            if (taken == 1) notices.Add(CommandNotice(command.Id, command.WorkerId, command.Kind, command.ProjectId));
        }
        return notices;
    }

    private async Task<List<Notice>> ConfigNotices(OrchestratorContext db, Project project, string cause)
    {
        // La configuración de un proyecto que no está en marcha ni en pausa no afecta a nadie.
        if (project.Status is not ("running" or "paused")) return [];
        var config = await Config(db, project);
        var workers = await db.Workers.OrderBy(w => w.Id).Select(w => w.Id).ToListAsync();
        return workers
            .Select(w => new Notice(w, $"config-{project.Id}-{project.Revision}-{cause}", "ConfigurationChanged", config))
            .ToList();
    }

    public async Task<(ProjectConfig Config, List<Notice> Notices)> UpdateConfig(long projectId, UpdateConfigRequest request)
    {
        return await database.InTransaction(async db =>
        {
            var project = await LockProject(db, projectId) ?? throw new ApiException(404, "no existe el proyecto");
            var old = await Config(db, project);
            var active = request.ActiveWorkers ?? old.ActiveWorkers;
            var cadence = request.MaxBlocksPerSecond ?? old.MaxBlocksPerSecond;
            var stoneQuota = request.StoneQuota ?? old.StoneQuota;
            var cobbleQuota = request.CobbleQuota ?? old.CobbleQuota;
            var sites = request.Storage is not null || request.Openings is not null || request.Server is not null;
            if (sites && project.Status is not ("created" or "paused"))
                throw new ApiException(409, "los sitios, los accesos y el servidor solo se cambian sin iniciar o en pausa");
            string[] errors =
            [
                .. Planner.Validate(active, cadence, stoneQuota, cobbleQuota),
                .. Planner.ValidateSites(request.Storage, request.Openings),
            ];
            if (errors.Length > 0) throw new ApiException(400, errors);

            if (request.Storage is { } storage)
            {
                await db.StorageLocations.Where(s => s.ProjectId == projectId).ExecuteDeleteAsync();
                db.StorageLocations.AddRange(StorageRows(projectId, storage));
            }
            if (request.Openings is { } openings)
            {
                await db.ProjectOpenings.Where(o => o.ProjectId == projectId).ExecuteDeleteAsync();
                db.ProjectOpenings.AddRange(OpeningRows(projectId, openings));
            }
            if (request.Server is { } address)
            {
                var server = string.IsNullOrWhiteSpace(address) ? null : await RequireServer(db, address);
                await db.Projects.Where(p => p.Id == projectId).ExecuteUpdateAsync(s => s.SetProperty(p => p.Server, server));
                project.Server = server;
            }

            var revision = project.Revision + 1;
            AddRevision(db, projectId, revision, active, cadence, stoneQuota, cobbleQuota);
            await db.SaveChangesAsync();
            // Si una cuota sube por encima de lo depositado, se volverá a avisar al llenarse las dos.
            var reached = old.StoneDeposited >= stoneQuota && old.CobbleDeposited >= cobbleQuota;
            var alreadyNotified = project.QuotaReachedAt is not null;
            DateTimeOffset? now = Now;
            await db.Projects.Where(p => p.Id == projectId).ExecuteUpdateAsync(s =>
            {
                s.SetProperty(p => p.Revision, revision);
                if (reached) s.SetProperty(p => p.QuotaReachedAt, p => p.QuotaReachedAt ?? now);
                else s.SetProperty(p => p.QuotaReachedAt, (DateTimeOffset?)null);
            });
            if (reached && !alreadyNotified) await AddEvent(db, "quota_reached", projectId);

            project.Revision = revision;
            var notices = await ConfigNotices(db, project, "update");
            return (await Config(db, project), notices);
        });
    }

    public async Task<ProjectView> GetProject(long projectId)
    {
        return await database.InTransaction(async db =>
        {
            var project = await FindProject(db, projectId) ?? throw new ApiException(404, "no existe el proyecto");
            var layers = await ReadLayers(db, projectId);
            var alerts = await ReadAlerts(db.Events
                .Where(e => e.ProjectId == projectId && (e.Kind == "repeated_rework" || e.Kind == "quota_reached" || e.Kind == "WAITING_FOR_OPERATOR"
                    || e.Kind == "worker_dead" || AlertKinds.Contains(e.Kind)))
                .OrderBy(e => e.Id));
            return new ProjectView(project.Id, project.Name, project.Status, await Config(db, project), layers, alerts);
        });
    }

    private static async Task<List<LayerView>> ReadLayers(OrchestratorContext db, long projectId)
    {
        var sectors = await (
            from s in db.Sectors
            where s.Layer.ProjectId == projectId
            join a in db.Assignments.Where(a => a.EndedAt == null) on s.Id equals a.SectorId into open
            from a in open.DefaultIfEmpty()
            orderby s.Layer.Number, s.Iz, s.Ix
            select new
            {
                Layer = s.Layer.Number, s.Ix, s.Iz, s.Status, s.Generation, s.ReworkCount, s.BlocksCleared,
                WorkerId = (long?)a!.WorkerId,
            }).ToListAsync();
        var byLayer = sectors.ToLookup(s => s.Layer,
            s => new SectorView(s.Ix, s.Iz, s.Status, s.Generation, s.ReworkCount, s.BlocksCleared, s.WorkerId));
        var layers = await db.Layers.Where(l => l.ProjectId == projectId).OrderBy(l => l.Number).ToListAsync();
        return layers.Select(l =>
        {
            var own = byLayer[l.Number].ToList();
            return new LayerView(l.Number, l.MinY, l.MaxY, l.Status, own.Count, own.Count(s => s.Status == "verified"), own);
        }).ToList();
    }

    /// <summary>Los eventos en el orden pedido, con el piso y el sector de los que se refieren a uno.</summary>
    private static async Task<List<AlertView>> ReadAlerts(IQueryable<EventEntry> events)
    {
        var rows = await events.Select(e => new
        {
            e.Kind, e.WorkerId, Layer = (int?)e.Sector!.Layer.Number, Ix = (int?)e.Sector!.Ix, Iz = (int?)e.Sector!.Iz, e.CreatedAt,
        }).ToListAsync();
        return rows.Select(r => new AlertView(r.Kind, r.WorkerId, r.Layer,
            r.Ix is { } ix && r.Iz is { } iz ? new SectorRef(ix, iz) : null, r.CreatedAt)).ToList();
    }

    private static byte[] Hash(string token) => SHA256.HashData(Encoding.UTF8.GetBytes(token));

    public async Task<CreatedWorker> CreateWorker(string name)
    {
        if (string.IsNullOrWhiteSpace(name)) throw new ApiException(400, "name: falta el nombre");
        var token = Convert.ToHexString(RandomNumberGenerator.GetBytes(32));
        try
        {
            var id = await database.InTransaction(async db =>
            {
                var worker = new Worker { Name = name, TokenHash = Hash(token), CreatedAt = Now };
                db.Workers.Add(worker);
                await db.SaveChangesAsync();
                return worker.Id;
            });
            return new CreatedWorker(id, name, token);
        }
        catch (Exception e) when (UniqueViolation(e) is not null)
        {
            throw new ApiException(409, "ya existe un worker con ese nombre");
        }
    }

    public Task<long?> Authenticate(string token)
    {
        var hash = Hash(token);
        return database.InTransaction(db => db.Workers.Where(w => w.TokenHash == hash).Select(w => (long?)w.Id).FirstOrDefaultAsync());
    }

    public Task<List<WorkerView>> ListWorkers(IReadOnlySet<long> connected) => database.InTransaction(async db =>
    {
        var rows = await (
            from w in db.Workers
            join a in db.Assignments.Where(a => a.EndedAt == null) on w.Id equals a.WorkerId into open
            from a in open.DefaultIfEmpty()
            orderby w.Id
            select new { w.Id, w.Name, w.State, w.LastSeenAt, AssignmentId = (long?)a!.Id }).ToListAsync();
        return rows.Select(r => new WorkerView(r.Id, r.Name, r.State, connected.Contains(r.Id), r.LastSeenAt, r.AssignmentId)).ToList();
    });
}
