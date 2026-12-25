using System.Diagnostics;
using System.Net.WebSockets;
using System.Text.Json;
using System.Threading.Channels;
using Orchestrator;

namespace Simulator;

/// <summary>Lo que se le puede pedir a todos los workers desde la consola.</summary>
public sealed class Faults
{
    private int reworks;

    /// <summary>Cuántos repasos más encontrarán bloques.</summary>
    public int PendingReworks { get => Volatile.Read(ref reworks); set => Volatile.Write(ref reworks, value); }

    public bool TakeRework()
    {
        if (Interlocked.Decrement(ref reworks) >= 0) return true;
        Interlocked.Increment(ref reworks);
        return false;
    }
}

/// <summary>
/// Un worker de mentira con el reloj real. Cumple el contrato del README: la bienvenida manda, late cada 2 s,
/// se detiene solo a los 7 s sin confirmación y tras reconectar reenvía lo pendiente antes del primer latido.
/// Todo su estado lo maneja un único bucle.
/// </summary>
public sealed class SimulatedWorker(int number, string name, string token, Uri address, double speed, Faults faults)
{
    private sealed record Work(long Assignment, int Generation, TaskAssignedBody Body)
    {
        public double Done { get; set; }
        public int Volume => (Body.Box.Max.X - Body.Box.Min.X + 1) * (Body.Box.Max.Y - Body.Box.Min.Y + 1)
                             * (Body.Box.Max.Z - Body.Box.Min.Z + 1);
    }

    private sealed record Sent(Envelope Message, long At);

    private readonly Dictionary<string, Sent> unconfirmed = [];
    private Work? task;
    private long projectId;
    private double cadence = 20;
    private bool paused;
    private long seq;
    private long lastConfirmed;
    private string state = "";
    private volatile bool unplugged;

    public int Number => number;
    public string Name => name;

    /// <summary>Desenchufado: corta la conexión y no vuelve hasta que se le enchufe.</summary>
    public bool Unplugged { get => unplugged; set => unplugged = value; }

    public async Task Run(CancellationToken stop)
    {
        while (!stop.IsCancellationRequested)
        {
            if (!unplugged)
            {
                try
                {
                    await Session(stop);
                }
                catch (Exception e) when (e is WebSocketException or IOException or ChannelClosedException)
                {
                    // Orquestador caído: se reintenta.
                }
                catch (OperationCanceledException)
                {
                    break;
                }
            }
            SelfStop();
            try { await Task.Delay(1000, stop); }
            catch (OperationCanceledException) { break; }
        }
    }

    private bool stopped;

    private void SelfStop()
    {
        if (task is not null && Stopwatch.GetElapsedTime(lastConfirmed) >= TimeSpan.FromSeconds(7)) stopped = true;
    }

    private async Task Session(CancellationToken stop)
    {
        using var socket = new ClientWebSocket();
        socket.Options.SetRequestHeader("Authorization", "Bearer " + token);
        await socket.ConnectAsync(address, stop);
        using var session = CancellationTokenSource.CreateLinkedTokenSource(stop);
        var incoming = Channel.CreateUnbounded<Envelope>();
        var reader = Read(socket, incoming.Writer, session.Token);
        try
        {
            var registered = Stopwatch.GetTimestamp();
            await Write(socket, NewMessage("WorkerRegistered", new WorkerRegisteredBody("simulador"), task), stop);
            var first = await incoming.Reader.ReadAsync(stop);
            var welcome = Protocol.Read<WelcomeBody>(first.Body);
            lastConfirmed = registered;
            Apply(welcome.Config);
            paused = welcome.Config?.ProjectStatus == "paused";
            state = "";

            // Primero lo que quedó sin confirmar, con el mismo id.
            foreach (var pending in unconfirmed.Values.OrderBy(p => p.Message.Seq).ToList())
            {
                await Write(socket, pending.Message, stop);
                unconfirmed[pending.Message.Id] = pending with { At = Stopwatch.GetTimestamp() };
            }
            var finishing = unconfirmed.Values.Any(p => p.Message.Type == "TaskCompleted" && p.Message.Assignment == task?.Assignment);

            if (welcome.Assignment is { } given && given.AssignmentId == task?.Assignment)
                stopped = false;
            else
            {
                if (task is not null && !finishing)
                    await Send(socket, "WorkerStopped", new WorkerStoppedBody("reconnect"), task, stop);
                task = null;
                if (welcome.Assignment is { } current && !unconfirmed.Values.Any(p => p.Message.Assignment == current.AssignmentId))
                    await Adopt(socket, new Work(current.AssignmentId, current.Generation, current.Task), stop);
            }

            long heartbeat = 0, progress = 0, previous = Stopwatch.GetTimestamp();
            while (!unplugged && socket.State == WebSocketState.Open && !reader.IsCompleted)
            {
                while (incoming.Reader.TryRead(out var message)) await Handle(socket, message, stop);

                var elapsed = Stopwatch.GetElapsedTime(previous).TotalSeconds;
                previous = Stopwatch.GetTimestamp();
                SelfStop();

                if (heartbeat == 0 || Stopwatch.GetElapsedTime(heartbeat) >= TimeSpan.FromSeconds(2))
                {
                    heartbeat = Stopwatch.GetTimestamp();
                    await Send(socket, "Heartbeat", new HeartbeatBody(Status()), stopped ? null : task, stop);
                }

                var next = task is null ? "WAITING_FOR_ASSIGNMENT" : paused || stopped ? "PAUSED" : "MINING";
                if (next != state)
                {
                    state = next;
                    await Send(socket, "WorkerStateChanged", new WorkerStateChangedBody(state), null, stop);
                }

                if (task is { } work && !paused && !stopped)
                {
                    // Un repaso solo mira: tarda la cuarta parte.
                    var rate = cadence * speed * (work.Body.Kind == "verify" ? 4 : 1);
                    work.Done = Math.Min(work.Volume, work.Done + rate * elapsed);
                    if (work.Done >= work.Volume)
                        await Complete(socket, work, stop);
                    else if (work.Body.Kind == "mine" && Stopwatch.GetElapsedTime(progress) >= TimeSpan.FromSeconds(2))
                    {
                        progress = Stopwatch.GetTimestamp();
                        await Send(socket, "TaskProgress", new TaskProgressBody((int)work.Done), work, stop);
                    }
                }
                await Task.Delay(100, stop);
            }
        }
        finally
        {
            await session.CancelAsync();
            socket.Abort();
            await reader;
        }
    }

    /// <summary>Datos inventados pero estables por worker; el primero va herido, hambriento y con el pico al límite.</summary>
    private WorkerStatus Status()
    {
        var at = task?.Body.Box.Min ?? new Position(Number, 0, 0);
        var low = Number == 1;
        return new WorkerStatus(at, low ? 6 : 20, low ? 5 : 18, 36 - Number % 30, task is null ? 0 : 150,
            low ? 8 : 70, low ? 0 : 3, low ? 0 : 32, Number % 2 == 0 ? 108 : null);
    }

    private void Apply(ProjectConfig? config)
    {
        if (config is null) return;
        projectId = config.ProjectId;
        cadence = config.MaxBlocksPerSecond;
    }

    private async Task Adopt(ClientWebSocket socket, Work next, CancellationToken stop)
    {
        task = next;
        stopped = false;
        projectId = next.Body.ProjectId;
        await Send(socket, "TaskAcknowledged", new TaskAcknowledgedBody(), next, stop);
    }

    private async Task Complete(ClientWebSocket socket, Work work, CancellationToken stop)
    {
        var mining = work.Body.Kind == "mine";
        bool? clean = mining ? null : !faults.TakeRework();
        await Send(socket, "TaskCompleted", new TaskCompletedBody(mining ? work.Volume : 0, clean), work, stop);
        // La piedra recogida cuenta para las cuotas: la mitad de cada tipo.
        if (mining)
            await Send(socket, "DepositMade", new DepositMadeBody(projectId,
                [new ItemCount("minecraft:stone", work.Volume / 2), new ItemCount("minecraft:cobblestone", work.Volume - work.Volume / 2)]),
                null, stop);
        task = null;
    }

    private async Task Handle(ClientWebSocket socket, Envelope message, CancellationToken stop)
    {
        switch (message.Type)
        {
            case "Ack":
                var ack = Protocol.Read<AckBody>(message.Body);
                if (!unconfirmed.Remove(ack.ReplyTo, out var sent)) break;
                if (sent.At > lastConfirmed) lastConfirmed = sent.At;
                if (ack.Status == "rejected" && ack.Reason is "stale_assignment" or "lease_expired" or "project_stopped"
                    && task is { } lost && lost.Assignment == sent.Message.Assignment)
                {
                    task = null;
                    await Send(socket, "WorkerStopped", new WorkerStoppedBody(ack.Reason), lost, stop);
                }
                break;
            case "TaskAssigned":
                var next = new Work(message.Assignment!.Value, message.Generation!.Value,
                    Protocol.Read<TaskAssignedBody>(message.Body));
                if (next.Assignment != task?.Assignment &&
                    !unconfirmed.Values.Any(p => p.Message.Type == "TaskCompleted" && p.Message.Assignment == next.Assignment))
                    await Adopt(socket, next, stop);
                break;
            case "CommandIssued":
                var command = Protocol.Read<CommandIssuedBody>(message.Body);
                paused = command.Command == "pause";
                if (command.Command == "stop" && task is { } current)
                {
                    task = null;
                    await Send(socket, "WorkerStopped", new WorkerStoppedBody("stop"), current, stop);
                }
                await Send(socket, "CommandAcknowledged", new CommandAcknowledgedBody(command.CommandId), null, stop);
                break;
            case "ConfigurationChanged":
                Apply(Protocol.Read<ProjectConfig>(message.Body));
                break;
        }
    }

    private Envelope NewMessage(string type, object body, Work? about) => new(
        Protocol.Version, Guid.NewGuid().ToString("N"), ++seq, type,
        JsonSerializer.SerializeToElement(body, body.GetType(), Protocol.Json), about?.Assignment, about?.Generation);

    private async Task Send(ClientWebSocket socket, string type, object body, Work? about, CancellationToken stop)
    {
        var message = NewMessage(type, body, about);
        // Un latido viejo no vale nada: no se reenvía.
        if (type == "Heartbeat")
            foreach (var old in unconfirmed.Where(p => p.Value.Message.Type == "Heartbeat" &&
                         Stopwatch.GetElapsedTime(p.Value.At) > TimeSpan.FromSeconds(10)).Select(p => p.Key).ToList())
                unconfirmed.Remove(old);
        unconfirmed[message.Id] = new Sent(message, Stopwatch.GetTimestamp());
        await Write(socket, message, stop);
    }

    private static async Task Write(ClientWebSocket socket, Envelope message, CancellationToken stop) =>
        await socket.SendAsync(JsonSerializer.SerializeToUtf8Bytes(message, Protocol.Json), WebSocketMessageType.Text, true, stop);

    private static async Task Read(ClientWebSocket socket, ChannelWriter<Envelope> writer, CancellationToken stop)
    {
        var chunk = new byte[16 * 1024];
        using var buffer = new MemoryStream();
        try
        {
            while (true)
            {
                var result = await socket.ReceiveAsync(chunk.AsMemory(), stop);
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
}
