namespace Orchestrator;

public record CreateProjectRequest(
    string Name, Box Box, IReadOnlyList<StorageLocation>? Storage = null,
    int LayerHeight = 5, int SectorSize = 16,
    int ActiveWorkers = 8, double MaxBlocksPerSecond = 20, int StoneQuota = 34560, int CobbleQuota = 34560,
    bool RepairWalls = true, IReadOnlyList<Box>? Openings = null, RampRequest? Ramp = null, string? Server = null);

/// <summary>Lado del área por fuera del cual baja la rampa: north, south, east o west.</summary>
public record RampRequest(string Side);

/// <summary>
/// Lo que no llega no cambia. Storage y Openings reemplazan la lista entera y, como Server, solo se admiten con el
/// proyecto sin iniciar o en pausa. Un Server vacío quita el servidor de destino.
/// </summary>
public record UpdateConfigRequest(int? ActiveWorkers = null, double? MaxBlocksPerSecond = null, int? StoneQuota = null,
    int? CobbleQuota = null, IReadOnlyList<StorageLocation>? Storage = null, IReadOnlyList<Box>? Openings = null,
    string? Server = null);

public record ServerRequest(string Address);

public record SectorView(int Ix, int Iz, string Status, int Generation, int ReworkCount, int BlocksCleared, long? WorkerId);
public record LayerView(int Number, int MinY, int MaxY, string Status, int TotalSectors, int VerifiedSectors, IReadOnlyList<SectorView> Sectors);
public record AlertView(string Kind, long? WorkerId, int? Layer, SectorRef? Sector, DateTimeOffset At);
public record ProjectView(long Id, string Name, string Status, ProjectConfig Config, IReadOnlyList<LayerView> Layers, IReadOnlyList<AlertView> Alerts);

public record CreateWorkerRequest(string Name);
public record CreatedWorker(long Id, string Name, string Token);
public record WorkerView(long Id, string Name, string State, bool Connected, DateTimeOffset? LastSeenAt, long? AssignmentId);

public record ErrorResponse(IReadOnlyList<string> Errors);

/// <summary>Fallo previsto de la API: se traduce a un código HTTP.</summary>
public class ApiException(int status, params string[] errors) : Exception(string.Join("; ", errors))
{
    public int Status { get; } = status;
    public IReadOnlyList<string> Errors { get; } = errors;
}
