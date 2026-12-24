using System.Collections.Concurrent;
using System.Net.WebSockets;
using System.Text.Json;

namespace Orchestrator;

/// <summary>Las conexiones abiertas, único estado en memoria, y el transporte por WebSocket.</summary>
public sealed class WorkerHub(Engine engine, TimeProvider time, OrchestratorOptions options,
    IHostApplicationLifetime lifetime, ILogger<WorkerHub> logger)
{
    private const int MaxMessageBytes = 64 * 1024;
    private static readonly TimeSpan SendTimeout = TimeSpan.FromSeconds(5);

    private sealed class Connection(WebSocket socket)
    {
        public WebSocket Socket { get; } = socket;
        public SemaphoreSlim SendLock { get; } = new(1, 1);
        public long Seq;
        public long LastReceivedTicks;
        /// <summary>Ya envió su primer latido, después de lo que tuviera pendiente: puede recibir trabajo.</summary>
        public volatile bool Ready;
    }

    private readonly ConcurrentDictionary<long, Connection> connections = new();

    public IReadOnlySet<long> Connected => connections.Keys.ToHashSet();

    /// <summary>Los que además han hablado hace menos de un plazo: un enlace muerto sin cerrar no recibe trabajo.</summary>
    private List<long> Responsive()
    {
        var limit = (time.GetUtcNow() - options.Lease).UtcTicks;
        return connections.Where(c => c.Value.Ready && Interlocked.Read(ref c.Value.LastReceivedTicks) > limit)
            .Select(c => c.Key).ToList();
    }

    public async Task Dispatch() => await Send(await engine.Dispatch(Responsive()));

    public async Task Send(IEnumerable<Notice> notices)
    {
        foreach (var n in notices)
            if (connections.TryGetValue(n.WorkerId, out var connection))
                await Send(connection, n.Id, n.Type, n.Body, n.Assignment, n.Generation);
    }

    private async Task Send(Connection connection, string id, string type, object body, long? assignment = null,
        int? generation = null, bool locked = false)
    {
        if (!locked) await connection.SendLock.WaitAsync();
        try
        {
            if (connection.Socket.State != WebSocketState.Open) return;
            var envelope = new Envelope(Protocol.Version, id, ++connection.Seq, type,
                JsonSerializer.SerializeToElement(body, body.GetType(), Protocol.Json), assignment, generation);
            using var timeout = new CancellationTokenSource(SendTimeout);
            await connection.Socket.SendAsync(JsonSerializer.SerializeToUtf8Bytes(envelope, Protocol.Json),
                WebSocketMessageType.Text, true, timeout.Token);
        }
        catch (Exception e) when (e is WebSocketException or OperationCanceledException or ObjectDisposedException)
        {
            // Lo no entregado se recupera al reconectar: la bienvenida trae la asignación y las órdenes pendientes.
            connection.Socket.Abort();
        }
        finally
        {
            if (!locked) connection.SendLock.Release();
        }
    }

    public async Task Serve(HttpContext context)
    {
        if (!context.WebSockets.IsWebSocketRequest)
        {
            context.Response.StatusCode = 400;
            return;
        }
        using var socket = await context.WebSockets.AcceptWebSocketAsync();
        using var stop = CancellationTokenSource.CreateLinkedTokenSource(context.RequestAborted, lifetime.ApplicationStopping);
        try
        {
            var header = context.Request.Headers.Authorization.ToString();
            var workerId = header.StartsWith("Bearer ", StringComparison.Ordinal)
                ? await engine.Authenticate(header["Bearer ".Length..])
                : null;
            if (workerId is null)
            {
                await Close(socket, WebSocketCloseStatus.PolicyViolation, "invalid_credential");
                return;
            }
            await Session(socket, workerId.Value, stop.Token);
        }
        catch (Exception e) when (e is WebSocketException or OperationCanceledException)
        {
            socket.Abort();
        }
        catch (Exception e)
        {
            logger.LogError(e, "Error atendiendo a un worker");
            await Close(socket, WebSocketCloseStatus.InternalServerError, "server_error");
        }
    }

    private async Task Session(WebSocket socket, long workerId, CancellationToken stop)
    {
        var (first, error) = await Receive(socket, stop);
        if (first is null || first.Type != "WorkerRegistered")
        {
            await Close(socket, WebSocketCloseStatus.PolicyViolation, error ?? "expected_registration");
            return;
        }
        try
        {
            Protocol.Read<WorkerRegisteredBody>(first.Body);
        }
        catch (JsonException)
        {
            await Close(socket, WebSocketCloseStatus.PolicyViolation, "invalid_message");
            return;
        }

        var connection = new Connection(socket) { LastReceivedTicks = time.GetUtcNow().UtcTicks };
        long sessionId = 0;
        try
        {
            // Con el envío tomado, nada puede adelantarse a la bienvenida.
            await connection.SendLock.WaitAsync(stop);
            try
            {
                connections.AddOrUpdate(workerId, connection, (_, old) =>
                {
                    old.Socket.Abort();
                    return connection;
                });
                var registration = await engine.Register(workerId);
                sessionId = registration.SessionId;
                await Send(connection, $"welcome-{sessionId}", "Welcome", registration.Welcome, locked: true);
                foreach (var command in registration.PendingCommands)
                    await Send(connection, command.Id, command.Type, command.Body, locked: true);
            }
            finally
            {
                connection.SendLock.Release();
            }
            await Dispatch();

            while (socket.State == WebSocketState.Open)
            {
                var (message, problem) = await Receive(socket, stop);
                if (message is null)
                {
                    if (problem is not null) await Close(socket, WebSocketCloseStatus.PolicyViolation, problem);
                    break;
                }
                Interlocked.Exchange(ref connection.LastReceivedTicks, time.GetUtcNow().UtcTicks);
                var handled = await engine.Handle(workerId, sessionId, message);
                await Send(connection, $"ack-{message.Id}", "Ack",
                    new AckBody(message.Id, handled.Reply.Status, handled.Reply.Reason));
                await Send(handled.Notices);
                if (message.Type == "Heartbeat") connection.Ready = true;
                await Dispatch();
            }
            if (socket.State == WebSocketState.CloseReceived)
                await Close(socket, WebSocketCloseStatus.NormalClosure, "bye");
        }
        finally
        {
            connections.TryRemove(new KeyValuePair<long, Connection>(workerId, connection));
            if (sessionId != 0)
            {
                try { await engine.CloseSession(sessionId); }
                catch (Exception e) { logger.LogWarning(e, "No se pudo cerrar la sesión {Session}", sessionId); }
            }
        }
    }

    /// <returns>El mensaje, o el motivo para cerrar; ambos nulos si el otro extremo cerró.</returns>
    private static async Task<(Envelope? Message, string? Problem)> Receive(WebSocket socket, CancellationToken stop)
    {
        using var buffer = new MemoryStream();
        var chunk = new byte[4096];
        ValueWebSocketReceiveResult result;
        do
        {
            result = await socket.ReceiveAsync(chunk.AsMemory(), stop);
            if (result.MessageType == WebSocketMessageType.Close) return (null, null);
            buffer.Write(chunk, 0, result.Count);
            if (buffer.Length > MaxMessageBytes) return (null, "message_too_big");
        } while (!result.EndOfMessage);

        try
        {
            using var document = JsonDocument.Parse(buffer.ToArray());
            // La versión se mira antes que la forma: otra versión puede tener otra forma.
            if (document.RootElement.ValueKind != JsonValueKind.Object) return (null, "invalid_message");
            if (!document.RootElement.TryGetProperty("v", out var v) || v.ValueKind != JsonValueKind.Number
                || !v.TryGetInt32(out var version) || version != Protocol.Version)
                return (null, "unsupported_version");
            var envelope = document.RootElement.Deserialize<Envelope>(Protocol.Json)!;
            return envelope.Id.Length is > 0 and <= 100 ? (envelope, null) : (null, "invalid_message");
        }
        catch (JsonException)
        {
            return (null, "invalid_message");
        }
    }

    private static async Task Close(WebSocket socket, WebSocketCloseStatus status, string reason)
    {
        try
        {
            using var timeout = new CancellationTokenSource(SendTimeout);
            await socket.CloseOutputAsync(status, reason, timeout.Token);
        }
        catch (Exception e) when (e is WebSocketException or OperationCanceledException or ObjectDisposedException)
        {
            socket.Abort();
        }
    }
}

/// <summary>Revisa los plazos vencidos y reparte lo que haya quedado libre.</summary>
public sealed class Sweeper(Engine engine, WorkerHub hub, OrchestratorOptions options, ILogger<Sweeper> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        using var timer = new PeriodicTimer(options.SweepInterval);
        try
        {
            while (await timer.WaitForNextTickAsync(stoppingToken))
            {
                try
                {
                    await engine.Sweep();
                    await hub.Dispatch();
                    await hub.Send(await engine.CommandsToResend(hub.Connected.ToList()));
                }
                catch (Exception e)
                {
                    logger.LogError(e, "Fallo al revisar los plazos; se reintenta");
                }
            }
        }
        catch (OperationCanceledException)
        {
        }
    }
}
