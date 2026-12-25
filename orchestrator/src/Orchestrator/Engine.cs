using System.Collections.Concurrent;
using Microsoft.EntityFrameworkCore;
using Npgsql;
using Orchestrator.Db;

namespace Orchestrator;

/// <summary>
/// Reglas de reparto y de estados, sin saber nada del transporte. Salvo el último estado de cada jugador, no guarda
/// nada en memoria: todo sale de la base de datos. Los cambios de sectores se hacen con la fila del proyecto tomada.
/// </summary>
public sealed partial class Engine(IDbContextFactory<OrchestratorContext> database, TimeProvider time,
    OrchestratorOptions options, ILogger<Engine> logger)
{
    private DateTimeOffset Now => time.GetUtcNow();

    // Como arreglos: así EF los traduce a una lista en la consulta.
    private static readonly string[] AlertKinds = [.. WorkerAlerts.All];
    private static readonly string[] CauseKinds = [.. WorkerAlerts.ExplainWaiting];
    /// <summary>Cuánto explica una causa ya avisada que el worker se ponga a esperar.</summary>
    private static readonly TimeSpan CauseWindow = TimeSpan.FromSeconds(60);

    private readonly ConcurrentDictionary<long, (long Session, WorkerStatus Status)> statuses = new();

    private static Box BoxOf(Project p) => new(new Position(p.MinX, p.MinY, p.MinZ), new Position(p.MaxX, p.MaxY, p.MaxZ));

    private static Task<Project?> FindProject(OrchestratorContext db, long id) => db.Projects.FirstOrDefaultAsync(p => p.Id == id);

    private static IQueryable<Project> Active(OrchestratorContext db) =>
        db.Projects.Where(p => p.Status == "running" || p.Status == "paused");

    /// <summary>
    /// Toma la fila del proyecto hasta el final de la transacción y después lo lee: lo leído ya no lo puede cambiar
    /// nadie. Tiene que ser antes de mirar cualquier cosa de la que dependa una decisión.
    /// </summary>
    private static async Task<Project?> LockProject(OrchestratorContext db, long id)
    {
        var taken = await db.Projects.Where(p => p.Id == id)
            .ExecuteUpdateAsync(s => s.SetProperty(p => p.Version, p => p.Version + 1));
        return taken == 0 ? null : await FindProject(db, id);
    }

    private static async Task<Project?> LockActiveProject(OrchestratorContext db)
    {
        var taken = await Active(db).ExecuteUpdateAsync(s => s.SetProperty(p => p.Version, p => p.Version + 1));
        return taken == 0 ? null : await Active(db).FirstOrDefaultAsync();
    }

    private static async Task<ProjectConfig> Config(OrchestratorContext db, Project project)
    {
        var storage = await db.StorageLocations.Where(s => s.ProjectId == project.Id).OrderBy(s => s.Id).ToListAsync();
        var openings = await db.ProjectOpenings.Where(o => o.ProjectId == project.Id).OrderBy(o => o.Id).ToListAsync();
        var stone = await Deposited(db, project.Id, "minecraft:stone");
        var cobble = await Deposited(db, project.Id, "minecraft:cobblestone");
        var revision = await db.ConfigurationRevisions.SingleAsync(c => c.ProjectId == project.Id && c.Revision == project.Revision);
        return new ProjectConfig(project.Id, project.Status, project.Revision, revision.ActiveWorkers, revision.MaxBlocksPerSecond,
            revision.StoneQuota, stone, stone >= revision.StoneQuota, revision.CobbleQuota, cobble, cobble >= revision.CobbleQuota,
            stone >= revision.StoneQuota && cobble >= revision.CobbleQuota, BoxOf(project), project.LayerHeight, project.SectorSize,
            storage.Select(s => new StorageLocation(s.Category,
                new Position(s.ChestX, s.ChestY, s.ChestZ), new Position(s.StandX, s.StandY, s.StandZ))).ToList(),
            project.RepairWalls, openings.Select(o => new Box(new Position(o.MinX, o.MinY, o.MinZ), new Position(o.MaxX, o.MaxY, o.MaxZ))).ToList(),
            project.RampSide is { } side ? Ramp.Plan(BoxOf(project), side) : null, project.Server);
    }

    private static async Task<long> Deposited(OrchestratorContext db, long projectId, string item) =>
        await db.Deposits.Where(d => d.ProjectId == projectId && d.Item == item).SumAsync(d => (long?)d.Count) ?? 0;

    private Task AddEvent(OrchestratorContext db, string kind, long? projectId = null, long? workerId = null, long? sectorId = null)
    {
        db.Events.Add(new EventEntry { ProjectId = projectId, WorkerId = workerId, SectorId = sectorId, Kind = kind, CreatedAt = Now });
        return db.SaveChangesAsync();
    }

    private static PostgresException? UniqueViolation(Exception e) =>
        (e as PostgresException ?? e.InnerException as PostgresException) is { SqlState: PostgresErrorCodes.UniqueViolation } found
            ? found
            : null;
}
