using Microsoft.EntityFrameworkCore;
using Orchestrator.Db;

namespace Orchestrator;

public sealed partial class Engine
{
    private static readonly TimeSpan RateWindow = TimeSpan.FromSeconds(60);
    private static readonly TimeSpan MinRateWindow = TimeSpan.FromSeconds(15);
    private const int MaxAlerts = 50;

    public Task<List<ProjectSummary>> ListProjects() => database.InTransaction(db => db.Projects
        .OrderByDescending(p => p.Id)
        .Select(p => new ProjectSummary(p.Id, p.Name, p.Status, p.CreatedAt))
        .ToListAsync());

    /// <summary>El proyecto en marcha o en pausa y, si no lo hay, el último creado.</summary>
    public Task<DashboardState> Dashboard(IReadOnlySet<long> connected) => database.InTransaction(async db =>
    {
        var project = await Active(db).FirstOrDefaultAsync()
                      ?? await db.Projects.OrderByDescending(p => p.Id).FirstOrDefaultAsync();
        DashboardProject? view = null;
        if (project is not null)
        {
            var layers = await ReadLayers(db, project.Id);
            view = new DashboardProject(project.Id, project.Name, project.Status, await Config(db, project), layers,
                await Progress(db, project, layers));
        }

        var rows = await (
            from w in db.Workers
            join a in db.Assignments.Where(a => a.EndedAt == null) on w.Id equals a.WorkerId into open
            from a in open.DefaultIfEmpty()
            orderby w.Id
            select new
            {
                w.Id, w.Name,
                // Sin un estado informado no se muestra el valor de relleno de la tabla.
                State = w.StateSession != null ? w.State : null,
                w.LastSeenAt,
                w.DeadAt,
                Task = a!.Kind,
                Layer = (int?)a!.Sector.Layer.Number,
                Ix = (int?)a!.Sector.Ix,
                Iz = (int?)a!.Sector.Iz,
                Blocks = (int?)a!.BlocksCleared,
                SectorBlocks = (int?)(a!.Sector.Layer.Number == Ramp.Layer
                    ? (a.Sector.Layer.MaxY - a.Sector.Layer.MinY + 1 - (Ramp.Height - 1)) * Ramp.Height
                    : (a.Sector.MaxX - a.Sector.MinX + 1) * (a.Sector.MaxZ - a.Sector.MinZ + 1)
                      * (a.Sector.Layer.MaxY - a.Sector.Layer.MinY + 1)),
            }).ToListAsync();
        var workers = rows.Select(r => new DashboardWorker(r.Id, r.Name, connected.Contains(r.Id),
            // Muerto se ve aunque su juego esté cerrado: sigue detenido.
            r.DeadAt != null ? "DEAD" : connected.Contains(r.Id) ? r.State : null, r.LastSeenAt, r.Task, r.Layer,
            r.Ix is { } ix && r.Iz is { } iz ? new SectorRef(ix, iz) : null,
            // Cero es que aún no ha informado de nada.
            r.Blocks == 0 ? null : r.Blocks, r.SectorBlocks, r.DeadAt != null,
            // Sin conexión no se muestra: sería un dato viejo presentado como actual.
            connected.Contains(r.Id) && statuses.TryGetValue(r.Id, out var last) ? last.Status : null)).ToList();

        var events = db.Events.Where(e => e.Kind == "quota_reached" || e.Kind == "rework" || e.Kind == "repeated_rework"
                                          || e.Kind == "lease_expired" || e.Kind == "worker_disconnected"
                                          || e.Kind == "WAITING_FOR_OPERATOR"
                                          || e.Kind == "worker_dead" || e.Kind == "threat_persists" || e.Kind == "dead_stranded"
                                          || e.Kind == "no_potions" || e.Kind == "no_food" || e.Kind == "no_pick"
                                          || e.Kind == "storage_full");
        if (project is null)
            events = events.Where(e => e.ProjectId == null);
        else
        {
            var (id, created) = (project.Id, project.CreatedAt);
            events = events.Where(e => e.ProjectId == id || (e.ProjectId == null && e.CreatedAt >= created));
        }
        return new DashboardState(Now, view, workers, await ReadAlerts(events.OrderByDescending(e => e.Id).Take(MaxAlerts)));
    });

    private async Task<ProgressView> Progress(OrchestratorContext db, Project project, IReadOnlyList<LayerView> layers)
    {
        var area = (long)project.SectorSize * project.SectorSize;
        long total = 0, cleared = 0;
        foreach (var layer in layers)
        {
            var height = layer.MaxY - layer.MinY + 1;
            var volume = layer.Number == Ramp.Layer ? (height - (Ramp.Height - 1)) * Ramp.Height : area * height;
            total += volume * layer.TotalSectors;
            cleared += layer.Sectors.Sum(s => Planner.IsExcavated(s.Status) ? volume : Math.Min(s.BlocksCleared, volume));
        }
        var open = layers.FirstOrDefault(l => l.Status is "mining" or "verifying")?.Number;

        double? rate = null, remaining = null;
        if (project.Status == "running")
        {
            // El ritmo se mide desde que está en marcha: el tiempo en pausa lo falsearía.
            var resumed = await db.Events.Where(e => e.ProjectId == project.Id && e.Kind == "project_running")
                .OrderByDescending(e => e.Id).Select(e => (DateTimeOffset?)e.CreatedAt).FirstOrDefaultAsync();
            var since = Now - RateWindow;
            if (resumed > since) since = resumed.Value;
            if (Now - since >= MinRateWindow)
            {
                // Por sector y no por asignación: quien retoma un sector a medias no vuelve a contar lo ya hecho.
                var recent = db.MetricSamples
                    .Where(m => m.SampledAt > since && m.Assignment.Sector.Layer.ProjectId == project.Id)
                    .Select(m => m.Assignment.SectorId);
                var done = await db.MetricSamples
                    .Where(m => recent.Contains(m.Assignment.SectorId))
                    .GroupBy(m => m.Assignment.SectorId)
                    .Select(g => g.Max(m => m.BlocksCleared)
                                 - (g.Max(m => m.SampledAt <= since ? (int?)m.BlocksCleared : null) ?? 0))
                    .SumAsync(x => (long?)x) ?? 0;
                rate = done / (Now - since).TotalSeconds;
                if (rate > 0) remaining = (total - cleared) / rate;
            }
        }
        return new ProgressView(cleared, total, open, rate, remaining);
    }
}
