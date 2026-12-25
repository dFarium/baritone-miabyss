using System.Text.Json;
using System.Text.Json.Serialization;

namespace Orchestrator;

// Contrato v1 entre workers y orquestador. Hay un ejemplo de cada mensaje en contracts/v1/.

public static class Protocol
{
    public const int Version = 1;

    public static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web)
    {
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
        RespectRequiredConstructorParameters = true,
        RespectNullableAnnotations = true,
    };

    public static T Read<T>(JsonElement element) =>
        element.Deserialize<T>(Json) ?? throw new JsonException("cuerpo vacío");
}

public record Envelope(int V, string Id, long Seq, string Type, JsonElement Body, long? Assignment = null, int? Generation = null);

public record Position(int X, int Y, int Z);
public record Box(Position Min, Position Max);
public record StorageLocation(string Category, Position Chest, Position Stand);

// Del worker
public record WorkerRegisteredBody(string ClientVersion);
public record HeartbeatBody;
public record TaskAcknowledgedBody;
public record TaskProgressBody(int BlocksCleared, Position? Position = null);
/// <summary>Clean solo tiene sentido en un repaso: false si encontró bloques u objetos valiosos.</summary>
public record TaskCompletedBody(int BlocksCleared, bool? Clean = null);
/// <summary>Alert: un aviso al usuario, threat_persists o dead_stranded.</summary>
public record WorkerStateChangedBody(string State, string? Alert = null);
public record ItemCount(string Item, int Count);
public record DepositMadeBody(long ProjectId, IReadOnlyList<ItemCount> Items);
public record WorkerStoppedBody(string Reason);
public record CommandAcknowledgedBody(long CommandId);

// Del orquestador
public record Timings(double HeartbeatSeconds, double SelfStopSeconds, double LeaseSeconds);
public record ProjectConfig(
    long ProjectId, string ProjectStatus, int Revision, int ActiveWorkers, double MaxBlocksPerSecond,
    int StoneQuota, long StoneDeposited, bool StoneReached, int CobbleQuota, long CobbleDeposited, bool CobbleReached,
    bool QuotaReached,
    Box Box, int LayerHeight, int SectorSize, IReadOnlyList<StorageLocation> Storage,
    bool RepairWalls, IReadOnlyList<Box> Openings, IReadOnlyList<Position>? Ramp = null);
public record SectorRef(int Ix, int Iz);
public record TaskAssignedBody(string Kind, long ProjectId, int Layer, SectorRef Sector, Box Box, bool? Ramp = null);
public record CurrentAssignment(long AssignmentId, int Generation, TaskAssignedBody Task);
public record WelcomeBody(long WorkerId, long SessionId, Timings Timings, ProjectConfig? Config = null, CurrentAssignment? Assignment = null);
public record AckBody(string ReplyTo, string Status, string? Reason = null);
public record CommandIssuedBody(long CommandId, string Command, long ProjectId);

/// <summary>Mensaje del orquestador para un worker, antes de numerarlo y enviarlo.</summary>
public record Notice(long WorkerId, string Id, string Type, object Body, long? Assignment = null, int? Generation = null);

public static class WorkerStates
{
    public static readonly IReadOnlySet<string> All = new HashSet<string>
    {
        "IDLE", "WAITING_FOR_ASSIGNMENT", "NAVIGATING", "MINING", "COLLECTING_ORES", "REPAIRING", "DEPOSITING",
        "RESTOCKING", "CONSUMING_POTION", "EATING", "RETREATING", "WAITING_FOR_SAFETY", "STORAGE_SATURATED",
        "DEAD", "WAITING_FOR_OPERATOR", "PAUSED", "DISCONNECTED", "ERROR",
    };
}
