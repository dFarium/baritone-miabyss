namespace Orchestrator;

// Lo que el orquestador envía al dashboard. Un valor nulo significa que no se sabe.

public record ProjectSummary(long Id, string Name, string Status, DateTimeOffset CreatedAt);

/// <summary>El volumen despejado son posiciones ya vacías, no roturas. El tiempo restante es una estimación.</summary>
public record ProgressView(long ClearedBlocks, long TotalBlocks, int? OpenLayer, double? BlocksPerSecond, double? RemainingSeconds);

public record DashboardProject(long Id, string Name, string Status, ProjectConfig Config, IReadOnlyList<LayerView> Layers,
    ProgressView Progress);

public record DashboardWorker(
    long Id, string Name, bool Connected, string? State, DateTimeOffset? LastSeenAt,
    string? Task, int? Layer, SectorRef? Sector, int? Blocks, int? SectorBlocks, bool Dead,
    WorkerStatus? Status = null);

public record DashboardState(DateTimeOffset ServerTime, DashboardProject? Project, IReadOnlyList<DashboardWorker> Workers,
    IReadOnlyList<AlertView> Alerts);
