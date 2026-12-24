namespace Orchestrator;

public record OrchestratorOptions
{
    public required string ConnectionString { get; init; }
    public int Port { get; init; } = 5280;

    public TimeSpan Lease { get; init; } = TimeSpan.FromSeconds(10);
    public TimeSpan Heartbeat { get; init; } = TimeSpan.FromSeconds(2);
    public TimeSpan SelfStop { get; init; } = TimeSpan.FromSeconds(7);
    public TimeSpan Grace { get; init; } = TimeSpan.FromSeconds(5);
    public TimeSpan ProgressSave { get; init; } = TimeSpan.FromSeconds(5);
    /// <summary>Cada cuánto se repite una orden que no se ha confirmado.</summary>
    public TimeSpan CommandResend { get; init; } = TimeSpan.FromSeconds(5);
    /// <summary>Cuánto espera para repartir tras arrancar con asignaciones abiertas.</summary>
    public TimeSpan RestartHold { get; init; } = TimeSpan.FromSeconds(10);
    /// <summary>Orígenes de navegador admitidos. Vacía: ninguno; la usará el dashboard.</summary>
    public IReadOnlyList<string> AllowedOrigins { get; init; } = [];
    /// <summary>Cuánto se recuerda un mensaje ya aplicado.</summary>
    public TimeSpan InboxRetention { get; init; } = TimeSpan.FromHours(1);
    /// <summary>Cada cuánto, en tiempo real, se revisan los plazos vencidos.</summary>
    public TimeSpan SweepInterval { get; init; } = TimeSpan.FromMilliseconds(500);
}
