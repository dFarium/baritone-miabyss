using Orchestrator.Db;

namespace Orchestrator;

public sealed partial class Engine
{
    private static readonly TimeSpan RateWindow = TimeSpan.FromSeconds(60);
    private static readonly TimeSpan MinRateWindow = TimeSpan.FromSeconds(15);
    private const int MaxAlerts = 50;

    public Task<List<ProjectSummary>> ListProjects() => db.InTransaction(tx => tx.Query(
        "SELECT id, name, status, created_at FROM projects ORDER BY id DESC",
        r => new ProjectSummary(r.GetInt64(0), r.GetString(1), r.GetString(2), r.GetFieldValue<DateTimeOffset>(3))));

    /// <summary>El proyecto en marcha o en pausa y, si no lo hay, el último creado.</summary>
    public Task<DashboardState> Dashboard(IReadOnlySet<long> connected) => db.InTransaction(async tx =>
    {
        var project = await ActiveProject(tx)
                      ?? await tx.One($"SELECT {ProjectColumns} FROM projects ORDER BY id DESC LIMIT 1", MapProject);
        DashboardProject? view = null;
        if (project is not null)
        {
            var layers = await ReadLayers(tx, project.Id);
            view = new DashboardProject(project.Id, project.Name, project.Status, await Config(tx, project), layers,
                await Progress(tx, project, layers));
        }

        var workers = await tx.Query(
            """
            SELECT w.id, w.name,
                   -- Sin un estado informado no se muestra el valor de relleno de la tabla.
                   CASE WHEN w.state_session IS NOT NULL THEN w.state END,
                   w.last_seen_at, a.kind, l.number, s.ix, s.iz, a.blocks_cleared,
                   (s.max_x - s.min_x + 1) * (s.max_z - s.min_z + 1) * (l.max_y - l.min_y + 1)
            FROM workers w
            LEFT JOIN assignments a ON a.worker_id = w.id AND a.ended_at IS NULL
            LEFT JOIN sectors s ON s.id = a.sector_id
            LEFT JOIN layers l ON l.id = s.layer_id
            ORDER BY w.id
            """,
            r => new DashboardWorker(r.GetInt64(0), r.GetString(1), connected.Contains(r.GetInt64(0)),
                connected.Contains(r.GetInt64(0)) && !r.IsDBNull(2) ? r.GetString(2) : null,
                r.IsDBNull(3) ? null : r.GetFieldValue<DateTimeOffset>(3),
                r.IsDBNull(4) ? null : r.GetString(4),
                r.IsDBNull(5) ? null : r.GetInt32(5),
                r.IsDBNull(6) ? null : new SectorRef(r.GetInt32(6), r.GetInt32(7)),
                // Cero es que aún no ha informado de nada.
                r.IsDBNull(8) || r.GetInt32(8) == 0 ? null : r.GetInt32(8),
                r.IsDBNull(9) ? null : r.GetInt32(9)));

        var alerts = await tx.Query(
            """
            SELECT e.kind, e.worker_id, l.number, s.ix, s.iz, e.created_at
            FROM events e LEFT JOIN sectors s ON s.id = e.sector_id LEFT JOIN layers l ON l.id = s.layer_id
            WHERE e.kind IN ('quota_reached','rework','repeated_rework','lease_expired','worker_disconnected')
              AND (e.project_id = @p OR (e.project_id IS NULL AND (@p::bigint IS NULL
                   OR e.created_at >= (SELECT created_at FROM projects WHERE id = @p))))
            ORDER BY e.id DESC LIMIT @max
            """,
            MapAlert, ("p", project?.Id), ("max", MaxAlerts));
        return new DashboardState(Now, view, workers, alerts);
    });

    private async Task<ProgressView> Progress(Tx tx, ProjectRow project, IReadOnlyList<LayerView> layers)
    {
        var area = (long)project.SectorSize * project.SectorSize;
        long total = 0, cleared = 0;
        foreach (var layer in layers)
        {
            var volume = area * (layer.MaxY - layer.MinY + 1);
            total += volume * layer.TotalSectors;
            cleared += layer.Sectors.Sum(s => Planner.IsExcavated(s.Status) ? volume : Math.Min(s.BlocksCleared, volume));
        }
        var open = layers.FirstOrDefault(l => l.Status is "mining" or "verifying")?.Number;

        double? rate = null, remaining = null;
        if (project.Status == "running")
        {
            // El ritmo se mide desde que está en marcha: el tiempo en pausa lo falsearía.
            var resumed = await tx.One(
                "SELECT created_at FROM events WHERE project_id = @p AND kind = 'project_running' ORDER BY id DESC LIMIT 1",
                r => Tuple.Create(r.GetFieldValue<DateTimeOffset>(0)), ("p", project.Id));
            var since = Now - RateWindow;
            if (resumed is not null && resumed.Item1 > since) since = resumed.Item1;
            if (Now - since >= MinRateWindow)
            {
                // Por sector y no por asignación: quien retoma un sector a medias no vuelve a contar lo ya hecho.
                var done = await tx.Scalar(
                    """
                    SELECT coalesce(sum(latest - earlier), 0) FROM (
                        SELECT max(m.blocks_cleared) AS latest,
                               coalesce(max(m.blocks_cleared) FILTER (WHERE m.sampled_at <= @since), 0) AS earlier
                        FROM metric_samples m JOIN assignments a ON a.id = m.assignment_id
                        WHERE a.sector_id IN (
                            SELECT a2.sector_id FROM metric_samples m2 JOIN assignments a2 ON a2.id = m2.assignment_id
                            JOIN sectors s ON s.id = a2.sector_id JOIN layers l ON l.id = s.layer_id
                            WHERE l.project_id = @p AND m2.sampled_at > @since)
                        GROUP BY a.sector_id) t
                    """,
                    ("p", project.Id), ("since", since)) ?? 0;
                rate = done / (Now - since).TotalSeconds;
                if (rate > 0) remaining = (total - cleared) / rate;
            }
        }
        return new ProgressView(cleared, total, open, rate, remaining);
    }
}
