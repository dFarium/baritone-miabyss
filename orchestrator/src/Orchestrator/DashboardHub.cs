using System.Collections.Concurrent;
using System.Text.Json;
using Microsoft.AspNetCore.SignalR;

namespace Orchestrator;

/// <summary>Los navegadores solo escuchan: las órdenes van por la API.</summary>
public sealed class DashboardHub(DashboardBroadcaster broadcaster) : Hub
{
    public override Task OnConnectedAsync()
    {
        broadcaster.Add(Context.ConnectionId);
        return Task.CompletedTask;
    }

    public override Task OnDisconnectedAsync(Exception? exception)
    {
        broadcaster.Remove(Context.ConnectionId);
        return Task.CompletedTask;
    }
}

/// <summary>
/// Un único lector para todos los navegadores: lee como mucho una vez por intervalo, nada si nadie mira,
/// y solo envía a todos cuando algo cambió.
/// </summary>
public sealed class DashboardBroadcaster(Engine engine, WorkerHub workers, IHubContext<DashboardHub> hub,
    OrchestratorOptions options, ILogger<DashboardBroadcaster> logger) : BackgroundService
{
    public const string StateMessage = "state";
    /// <summary>No se pudo leer la base: lo que tenga el navegador ya no es actual.</summary>
    public const string UnavailableMessage = "unavailable";

    private readonly ConcurrentDictionary<string, bool> watchers = new(); // true: aún no ha recibido el estado
    private readonly SemaphoreSlim arrived = new(0);
    private int reads;

    /// <summary>Lecturas hechas, para comprobar que no crecen con los navegadores ni sin ellos.</summary>
    public int Reads => Volatile.Read(ref reads);

    public void Add(string connection)
    {
        watchers[connection] = true;
        arrived.Release();
    }

    public void Remove(string connection) => watchers.TryRemove(connection, out _);

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        string? sent = null;
        try
        {
            while (!stoppingToken.IsCancellationRequested)
            {
                if (watchers.IsEmpty)
                {
                    sent = null;
                    await arrived.WaitAsync(stoppingToken);
                    continue;
                }

                // Quién es nuevo se mira antes de leer: así recibe una lectura posterior a su llegada.
                var fresh = watchers.Where(w => w.Value).Select(w => w.Key).ToList();
                try
                {
                    var state = await engine.Dashboard(workers.Connected);
                    Interlocked.Increment(ref reads);
                    // La hora cambia siempre y no cuenta como cambio.
                    var content = JsonSerializer.Serialize(state with { ServerTime = default }, Protocol.Json);
                    if (content != sent)
                        await hub.Clients.All.SendAsync(StateMessage, state, stoppingToken);
                    else if (fresh.Count > 0)
                        await hub.Clients.Clients(fresh).SendAsync(StateMessage, state, stoppingToken);
                    sent = content;
                    foreach (var connection in fresh) watchers.TryUpdate(connection, false, true);
                }
                catch (Exception e) when (e is not OperationCanceledException)
                {
                    logger.LogError(e, "No se pudo leer el estado para el dashboard");
                    sent = null;
                    await hub.Clients.All.SendAsync(UnavailableMessage, stoppingToken);
                }
                await Task.Delay(options.DashboardInterval, stoppingToken);
            }
        }
        catch (OperationCanceledException)
        {
        }
    }
}
