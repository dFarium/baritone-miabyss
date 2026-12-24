using Npgsql;
using Orchestrator.Db;

namespace Orchestrator;

/// <summary>
/// Reglas de reparto y de estados, sin saber nada del transporte. No guarda nada en memoria:
/// todo sale de la base de datos. Los cambios de sectores se hacen con la fila del proyecto bloqueada.
/// </summary>
public sealed partial class Engine(NpgsqlDataSource db, TimeProvider time, OrchestratorOptions options, ILogger<Engine> logger)
{
    private DateTimeOffset Now => time.GetUtcNow();

    private record ProjectRow(long Id, string Name, string Status, Box Box, int LayerHeight, int SectorSize, int Revision, bool QuotaNotified);

    private const string ProjectColumns =
        "id, name, status, min_x, min_y, min_z, max_x, max_y, max_z, layer_height, sector_size, revision, quota_reached_at IS NOT NULL";

    private static ProjectRow MapProject(NpgsqlDataReader r) => new(
        r.GetInt64(0), r.GetString(1), r.GetString(2),
        new Box(new Position(r.GetInt32(3), r.GetInt32(4), r.GetInt32(5)), new Position(r.GetInt32(6), r.GetInt32(7), r.GetInt32(8))),
        r.GetInt32(9), r.GetInt32(10), r.GetInt32(11), r.GetBoolean(12));

    private static Task<ProjectRow?> FindProject(Tx tx, long id, bool forUpdate = false) => tx.One(
        $"SELECT {ProjectColumns} FROM projects WHERE id = @id" + (forUpdate ? " FOR NO KEY UPDATE" : ""),
        MapProject, ("id", id));

    private static Task<ProjectRow?> ActiveProject(Tx tx, bool forUpdate = false) => tx.One(
        $"SELECT {ProjectColumns} FROM projects WHERE status IN ('running','paused')" + (forUpdate ? " FOR NO KEY UPDATE" : ""),
        MapProject);

    private static async Task<ProjectConfig> Config(Tx tx, ProjectRow project)
    {
        var storage = await tx.Query(
            "SELECT category, chest_x, chest_y, chest_z, stand_x, stand_y, stand_z FROM storage_locations WHERE project_id = @p ORDER BY id",
            r => new StorageLocation(r.GetString(0),
                new Position(r.GetInt32(1), r.GetInt32(2), r.GetInt32(3)),
                new Position(r.GetInt32(4), r.GetInt32(5), r.GetInt32(6))),
            ("p", project.Id));
        var deposited = await StoneDeposited(tx, project.Id);
        return (await tx.One(
            "SELECT active_workers, max_blocks_per_second, stone_quota FROM configuration_revisions WHERE project_id = @p AND revision = @r",
            r => new ProjectConfig(project.Id, project.Status, project.Revision, r.GetInt32(0), r.GetDouble(1), r.GetInt32(2),
                deposited, deposited >= r.GetInt32(2), project.Box, project.LayerHeight, project.SectorSize, storage),
            ("p", project.Id), ("r", project.Revision)))!;
    }

    private static async Task<long> StoneDeposited(Tx tx, long projectId) =>
        await tx.Scalar("SELECT sum(count) FROM deposits WHERE project_id = @p AND is_stone", ("p", projectId)) ?? 0;

    private Task AddEvent(Tx tx, string kind, long? projectId = null, long? workerId = null, long? sectorId = null) => tx.Exec(
        "INSERT INTO events (project_id, worker_id, sector_id, kind, created_at) VALUES (@p, @w, @s, @k, @now)",
        ("p", projectId), ("w", workerId), ("s", sectorId), ("k", kind), ("now", Now));
}
