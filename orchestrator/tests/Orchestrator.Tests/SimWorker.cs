using System.Net.WebSockets;
using System.Text.Json;
using System.Threading.Channels;

namespace Orchestrator.Tests;

/// <summary>
/// Worker de mentira que cumple el contrato: late cada 2 s, se detiene solo a los 7 s sin respuesta
/// (contados desde que envió el último mensaje confirmado) y obedece lo que diga la bienvenida.
/// Avanza solo cuando la prueba llama a Step.
/// </summary>
public sealed class SimWorker(string name, string token, FakeClock clock) : IAsyncDisposable
{
    private ClientWebSocket? socket;
    private Channel<Envelope> incoming = null!;
    private Task reader = Task.CompletedTask;
    private readonly Queue<Envelope> pushed = new();
    private readonly HashSet<long> finished = [];
    private long seq;
    private long lastConfirmed;
    private long lastHeartbeat;
    private int steps;
    private bool stoppedByItself;
    private bool paused;
    private (string Id, TaskCompletedBody Body, Held Held)? undelivered;

    public Held? Held { get; private set; }
    public bool Mining => Held is not null && !stoppedByItself && !paused;
    public bool Connected { get; private set; }
    public int StepsPerSector { get; set; } = 3;
    public int SelfStops { get; private set; }
    public bool AcknowledgesCommands { get; set; } = true;
    public List<string> Commands { get; } = [];
    public List<Held> Received { get; } = [];
    public List<string> Rejections { get; } = [];
    public WelcomeBody Welcome { get; private set; } = null!;
    public ProjectConfig? Config { get; private set; }

    public async Task Connect(Uri uri)
    {
        await Drop();
        socket = new ClientWebSocket();
        socket.Options.SetRequestHeader("Authorization", "Bearer " + token);
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        await socket.ConnectAsync(uri, timeout.Token);
        incoming = Channel.CreateUnbounded<Envelope>();
        reader = Read(socket, incoming.Writer);
        pushed.Clear();

        var sent = clock.GetTimestamp();
        await Write("WorkerRegistered", new WorkerRegisteredBody("sim"), Held, Guid.NewGuid().ToString("N"));
        var first = await Next() ?? throw new InvalidOperationException($"{name}: cerrado sin bienvenida");
        Assert.Equal("Welcome", first.Type);
        Welcome = Protocol.Read<WelcomeBody>(first.Body);
        Config = Welcome.Config;
        Connected = true;
        lastConfirmed = sent;
        paused = Config?.ProjectStatus == "paused";

        // Lo terminado y sin confirmar va primero, con el mismo id; el latido, al final.
        if (undelivered is { } late && await Send("TaskCompleted", late.Body, late.Held, late.Id) is { } answer)
        {
            undelivered = null;
            if (answer.Status == "rejected") Rejections.Add(answer.Reason!);
            else
            {
                finished.Add(late.Held.Assignment);
                Held = null;
            }
        }

        var current = Welcome.Assignment is { } given && !finished.Contains(given.AssignmentId) ? given : null;
        if (current is not null && current.AssignmentId == Held?.Assignment)
            stoppedByItself = false;
        else
        {
            var old = Held;
            Held = null;
            if (old is not null) await Send("WorkerStopped", new WorkerStoppedBody("reconnect"), old);
            if (current is not null) await Adopt(new Held(current.AssignmentId, current.Generation, current.Task));
        }
        lastHeartbeat = clock.GetTimestamp();
        await Send("Heartbeat", new HeartbeatBody(), Mining ? Held : null);
    }

    public async Task Step()
    {
        if (Held is not null && !stoppedByItself && clock.GetElapsedTime(lastConfirmed) >= TimeSpan.FromSeconds(7))
        {
            stoppedByItself = true;
            SelfStops++;
        }
        if (!Connected) return;
        await HandlePushed();

        if (clock.GetElapsedTime(lastHeartbeat) >= TimeSpan.FromSeconds(2))
        {
            lastHeartbeat = clock.GetTimestamp();
            var reply = await Send("Heartbeat", new HeartbeatBody(), Mining || paused ? Held : null);
            if (reply is { Status: "rejected" } && Held is { } lost)
            {
                Held = null;
                await Send("WorkerStopped", new WorkerStoppedBody(reply.Reason!), lost);
            }
        }

        if (!Mining) return;
        var held = Held!;
        if (++steps < StepsPerSector)
        {
            await Send("TaskProgress", new TaskProgressBody(steps * 100), held);
            return;
        }
        var body = new TaskCompletedBody(StepsPerSector * 100, held.Task.Kind == "verify" ? true : null);
        var id = Guid.NewGuid().ToString("N");
        var done = await Send("TaskCompleted", body, held, id);
        if (done is null)
        {
            undelivered = (id, body, held); // se reenvía al reconectar
            return;
        }
        if (done.Status == "rejected") Rejections.Add(done.Reason!);
        finished.Add(held.Assignment);
        Held = null;
        await HandlePushed();
    }

    private async Task HandlePushed()
    {
        while (incoming.Reader.TryRead(out var message)) pushed.Enqueue(message);
        while (pushed.TryDequeue(out var message))
            switch (message.Type)
            {
                case "TaskAssigned":
                    var next = new Held(message.Assignment!.Value, message.Generation!.Value,
                        Protocol.Read<TaskAssignedBody>(message.Body));
                    if (next.Assignment != Held?.Assignment && !finished.Contains(next.Assignment)) await Adopt(next);
                    break;
                case "CommandIssued":
                    var command = Protocol.Read<CommandIssuedBody>(message.Body);
                    Commands.Add(message.Id);
                    paused = command.Command == "pause";
                    if (command.Command == "stop" && Held is { } held)
                    {
                        Held = null;
                        await Send("WorkerStopped", new WorkerStoppedBody("stop"), held);
                    }
                    if (AcknowledgesCommands)
                        await Send("CommandAcknowledged", new CommandAcknowledgedBody(command.CommandId), null);
                    break;
                case "ConfigurationChanged":
                    Config = Protocol.Read<ProjectConfig>(message.Body);
                    break;
            }
    }

    private async Task Adopt(Held held)
    {
        Held = held;
        steps = 0;
        stoppedByItself = false;
        Received.Add(held);
        await Send("TaskAcknowledged", new TaskAcknowledgedBody(), held);
    }

    /// <summary>Termina su sector cuando ya no tiene conexión: la entrega queda pendiente.</summary>
    public void FinishOffline()
    {
        Assert.False(Connected);
        undelivered = (Guid.NewGuid().ToString("N"), new TaskCompletedBody(1280), Held!);
    }

    /// <summary>Envía y espera la confirmación. Null si la conexión se cortó.</summary>
    public async Task<AckBody?> Send(string type, object body, Held? held, string? id = null)
    {
        if (!Connected) return null;
        id ??= Guid.NewGuid().ToString("N");
        var sent = clock.GetTimestamp();
        if (!await Write(type, body, held, id)) return null;
        while (await Next() is { } message)
        {
            if (message.Type == "Ack" && Protocol.Read<AckBody>(message.Body) is { } ack && ack.ReplyTo == id)
            {
                lastConfirmed = sent;
                return ack;
            }
            pushed.Enqueue(message);
        }
        Connected = false;
        return null;
    }

    private async Task<bool> Write(string type, object body, Held? held, string id)
    {
        var envelope = new Envelope(1, id, ++seq, type, JsonSerializer.SerializeToElement(body, body.GetType(), Protocol.Json),
            held?.Assignment, held?.Generation);
        try
        {
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
            await socket!.SendAsync(JsonSerializer.SerializeToUtf8Bytes(envelope, Protocol.Json),
                WebSocketMessageType.Text, true, timeout.Token);
            return true;
        }
        catch (WebSocketException)
        {
            Connected = false;
            return false;
        }
    }

    private async Task<Envelope?> Next()
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        try { return await incoming.Reader.ReadAsync(timeout.Token); }
        catch (ChannelClosedException) { return null; }
    }

    private static async Task Read(ClientWebSocket socket, ChannelWriter<Envelope> writer)
    {
        var chunk = new byte[16 * 1024];
        using var buffer = new MemoryStream();
        try
        {
            while (true)
            {
                var result = await socket.ReceiveAsync(chunk.AsMemory(), CancellationToken.None);
                if (result.MessageType == WebSocketMessageType.Close) break;
                buffer.Write(chunk, 0, result.Count);
                if (!result.EndOfMessage) continue;
                writer.TryWrite(JsonSerializer.Deserialize<Envelope>(buffer.ToArray(), Protocol.Json)!);
                buffer.SetLength(0);
            }
        }
        catch (Exception e) when (e is WebSocketException or ObjectDisposedException or OperationCanceledException)
        {
        }
        finally
        {
            writer.TryComplete();
        }
    }

    /// <summary>Corta la conexión sin avisar, como un cliente que se cae. Conserva lo que estaba haciendo.</summary>
    public async Task Drop()
    {
        Connected = false;
        if (socket is null) return;
        socket.Abort();
        await reader;
        socket.Dispose();
        socket = null;
    }

    public async ValueTask DisposeAsync() => await Drop();
}
