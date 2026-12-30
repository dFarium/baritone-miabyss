namespace Orchestrator.Db;

// Una clase por tabla. El orden de las propiedades es el de las columnas en la migración.

public sealed class Project
{
    public long Id { get; set; }
    public string Name { get; set; } = null!;
    public string Status { get; set; } = null!;
    public int MinX { get; set; }
    public int MinY { get; set; }
    public int MinZ { get; set; }
    public int MaxX { get; set; }
    public int MaxY { get; set; }
    public int MaxZ { get; set; }
    public int LayerHeight { get; set; }
    public int SectorSize { get; set; }
    public int Revision { get; set; }
    public DateTimeOffset? QuotaReachedAt { get; set; }
    public DateTimeOffset CreatedAt { get; set; }
    /// <summary>
    /// Subirlo es la primera orden de toda operación que decide mirando varias filas: deja tomada la del proyecto
    /// hasta el final de la transacción, y esas operaciones pasan de una en una.
    /// </summary>
    public long Version { get; set; }
    /// <summary>Servidor de destino, o null. Sin clave foránea: 127.0.0.1 no está en la tabla.</summary>
    public string? Server { get; set; }
    /// <summary>Los workers sacan el mineral de las paredes y tapan lo abierto (docs/11-paredes.md).</summary>
    public bool RepairWalls { get; set; }
    /// <summary>Lado por el que baja la rampa al fondo (docs/08), o nulo si no hay que excavarla.</summary>
    public string? RampSide { get; set; }
}

public sealed class Layer
{
    public long Id { get; set; }
    public long ProjectId { get; set; }
    public int Number { get; set; }
    public int MinY { get; set; }
    public int MaxY { get; set; }
    public string Status { get; set; } = null!;
    public Project Project { get; set; } = null!;
}

public sealed class Sector
{
    public long Id { get; set; }
    public long LayerId { get; set; }
    public int Ix { get; set; }
    public int Iz { get; set; }
    public int MinX { get; set; }
    public int MinZ { get; set; }
    public int MaxX { get; set; }
    public int MaxZ { get; set; }
    public string Status { get; set; } = null!;
    public int Generation { get; set; }
    public int ReworkCount { get; set; }
    public int BlocksCleared { get; set; }
    /// <summary>Un vecino se volvió a excavar: el repaso en curso o pendiente de confirmar ya no basta.</summary>
    public bool Recheck { get; set; }
    public Layer Layer { get; set; } = null!;
}

public sealed class Worker
{
    public long Id { get; set; }
    public string Name { get; set; } = null!;
    public byte[] TokenHash { get; set; } = null!;
    public string State { get; set; } = null!;
    public long? StateSession { get; set; }
    public long StateSeq { get; set; }
    /// <summary>Dónde quedó: piso (su id, que no se repite entre proyectos) y sector del último que recibió.</summary>
    public long? LastLayer { get; set; }
    public int? LastIx { get; set; }
    public int? LastIz { get; set; }
    public DateTimeOffset? LastSeenAt { get; set; }
    public DateTimeOffset? ProgressSavedAt { get; set; }
    public DateTimeOffset CreatedAt { get; set; }
    /// <summary>Murió y el usuario no lo ha reactivado: no recibe trabajo.</summary>
    public DateTimeOffset? DeadAt { get; set; }
}

public sealed class WorkerSession
{
    public long Id { get; set; }
    public long WorkerId { get; set; }
    public DateTimeOffset ConnectedAt { get; set; }
    public DateTimeOffset? DisconnectedAt { get; set; }
}

public sealed class Assignment
{
    public long Id { get; set; }
    public long SectorId { get; set; }
    public long WorkerId { get; set; }
    public int Generation { get; set; }
    public string Kind { get; set; } = null!;
    public DateTimeOffset LeaseExpiresAt { get; set; }
    public DateTimeOffset? AcknowledgedAt { get; set; }
    public int BlocksCleared { get; set; }
    public DateTimeOffset CreatedAt { get; set; }
    public DateTimeOffset? EndedAt { get; set; }
    public string? EndReason { get; set; }
    public Sector Sector { get; set; } = null!;
}

public sealed class Command
{
    public long Id { get; set; }
    public long ProjectId { get; set; }
    public long WorkerId { get; set; }
    public string Kind { get; set; } = null!;
    public DateTimeOffset CreatedAt { get; set; }
    public DateTimeOffset SentAt { get; set; }
    public DateTimeOffset? AcknowledgedAt { get; set; }
    public DateTimeOffset? SupersededAt { get; set; }
}

public sealed class EventEntry
{
    public long Id { get; set; }
    public long? ProjectId { get; set; }
    public long? WorkerId { get; set; }
    public long? SectorId { get; set; }
    public string Kind { get; set; } = null!;
    public DateTimeOffset CreatedAt { get; set; }
    public Sector? Sector { get; set; }
}

public sealed class Deposit
{
    public long Id { get; set; }
    public long ProjectId { get; set; }
    public long WorkerId { get; set; }
    public string MessageId { get; set; } = null!;
    public string Item { get; set; } = null!;
    public int Count { get; set; }
    public bool IsStone { get; set; }
    public DateTimeOffset CreatedAt { get; set; }
}

public sealed class StorageEntry
{
    public long Id { get; set; }
    public long ProjectId { get; set; }
    public string Category { get; set; } = null!;
    public int ChestX { get; set; }
    public int ChestY { get; set; }
    public int ChestZ { get; set; }
    public int StandX { get; set; }
    public int StandY { get; set; }
    public int StandZ { get; set; }
}

/// <summary>Un acceso del proyecto: esas casillas de pared ni se sacan ni se tapan.</summary>
public sealed class ProjectOpening
{
    public long Id { get; set; }
    public long ProjectId { get; set; }
    public int MinX { get; set; }
    public int MinY { get; set; }
    public int MinZ { get; set; }
    public int MaxX { get; set; }
    public int MaxY { get; set; }
    public int MaxZ { get; set; }
}

public sealed class MetricSample
{
    public long Id { get; set; }
    public long WorkerId { get; set; }
    public long AssignmentId { get; set; }
    public int BlocksCleared { get; set; }
    public DateTimeOffset SampledAt { get; set; }
    public Assignment Assignment { get; set; } = null!;
}

public sealed class ConfigurationRevision
{
    public long ProjectId { get; set; }
    public int Revision { get; set; }
    public int ActiveWorkers { get; set; }
    public double MaxBlocksPerSecond { get; set; }
    public int StoneQuota { get; set; }
    public int CobbleQuota { get; set; }
    public DateTimeOffset CreatedAt { get; set; }
}

public sealed class InboxEntry
{
    public long WorkerId { get; set; }
    public string MessageId { get; set; } = null!;
    public string Status { get; set; } = null!;
    public string? Reason { get; set; }
    public DateTimeOffset ReceivedAt { get; set; }
}

public sealed class AllowedServer
{
    public string Address { get; set; } = null!;
}

/// <summary>Una vuelta de reparto (docs/20-grabacion.md). Solo se añaden filas.</summary>
public sealed class DispatchEntry
{
    public long Id { get; set; }
    public long ProjectId { get; set; }
    /// <summary>Huella de la situación: una vuelta igual a la anterior no se guarda.</summary>
    public string Signature { get; set; } = null!;
    public string Body { get; set; } = null!;
    public DateTimeOffset CreatedAt { get; set; }
}
