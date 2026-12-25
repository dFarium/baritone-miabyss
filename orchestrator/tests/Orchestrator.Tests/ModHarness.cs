using System.Collections.Concurrent;
using System.Diagnostics;
using System.Net;
using System.Net.Http.Json;
using Microsoft.Extensions.DependencyInjection;
using System.Net.Sockets;
using System.Text;
using Microsoft.AspNetCore.Builder;
using Microsoft.Extensions.Logging;

namespace Orchestrator.Tests;

// Piezas de las pruebas con el mod de verdad: el servicio con reloj real, el proceso Java y un intermediario
// que corta, enmudece o repite. Ver docs/12-mod-y-orquestador.md.

/// <summary>El servicio en un puerto libre con el reloj del sistema: el mod cuenta sus plazos en tiempo real.</summary>
public sealed class LiveService : IAsyncDisposable
{
    private WebApplication? app;
    private string connectionString = "";
    private readonly List<ModWorker> workers = [];
    private readonly string directory = Directory.CreateTempSubdirectory("orch-mod-").FullName;

    public HttpClient Http { get; private set; } = null!;
    public int Port { get; private set; }
    public string Terrain => Path.Combine(directory, "terreno");

    public static async Task<LiveService> Create(PostgresCluster cluster)
    {
        ModWorker.SkipWithoutClasspath();
        var service = new LiveService { connectionString = await cluster.NewDatabase() };
        await service.Start(0);
        return service;
    }

    public async Task Start(int port)
    {
        app = await OrchestratorApp.Build(
            new OrchestratorOptions { ConnectionString = connectionString, Port = port }, logLevel: LogLevel.None);
        await app.StartAsync();
        Port = new Uri(app.Urls.Single()).Port;
        Http?.Dispose();
        Http = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{Port}"), Timeout = TimeSpan.FromSeconds(20) };
    }

    public Task<DashboardState> Dashboard() => app!.Services.GetRequiredService<Engine>()
        .Dashboard(app.Services.GetRequiredService<WorkerHub>().Connected);

    public async Task Stop()
    {
        if (app is null) return;
        await app.StopAsync();
        await app.DisposeAsync();
        app = null;
    }

    /// <summary>Registra un worker y escribe su token en un archivo; el proceso se arranca aparte.</summary>
    public async Task<ModWorker> Register(string name)
    {
        var response = await Http.PostAsJsonAsync("/workers", new CreateWorkerRequest(name));
        var created = (await response.Content.ReadFromJsonAsync<CreatedWorker>())!;
        var token = Path.Combine(directory, name + ".token");
        await File.WriteAllTextAsync(token, created.Token);
        var worker = new ModWorker(token, Path.Combine(directory, name + ".pendientes.json"), Terrain);
        workers.Add(worker);
        return worker;
    }

    /// <summary>Proyecto en marcha de <paramref name="columns"/> × <paramref name="rows"/> sectores de 16 × 16.</summary>
    public async Task<long> StartProject(int columns, int rows, int layers = 1)
    {
        var request = new CreateProjectRequest("mod",
            new Box(new Position(0, 0, 0), new Position(columns * 16 - 1, layers * 5 - 1, rows * 16 - 1)));
        var response = await Http.PostAsJsonAsync("/projects", request);
        var project = (await response.Content.ReadFromJsonAsync<ProjectView>())!;
        (await Http.PostAsync($"/projects/{project.Id}/start", null)).EnsureSuccessStatusCode();
        return project.Id;
    }

    public Task<ProjectView> Project(long id) => Http.GetFromJsonAsync<ProjectView>($"/projects/{id}")!;

    public async Task<ProjectView> Completed(long id, int seconds = 40)
    {
        var clock = Stopwatch.StartNew();
        while (true)
        {
            var view = await Project(id);
            if (view.Status == "completed") return view;
            Assert.True(clock.Elapsed < TimeSpan.FromSeconds(seconds),
                "el proyecto no termina: " + string.Join(" ", view.Layers.SelectMany(l => l.Sectors).Select(s => s.Status))
                + "\n" + string.Join("\n---\n", workers.Select(w => w.Output)));
            await Task.Delay(200);
        }
    }

    /// <summary>Cada sector se excavó y se repasó una sola vez, y nunca hubo dos excavando el mismo.</summary>
    public static void AssertCleanRun(ProjectView view, params ModWorker[] all)
    {
        Assert.All(view.Layers.SelectMany(l => l.Sectors), s => Assert.Equal(("verified", 2), (s.Status, s.Generation)));
        Assert.All(all, w => Assert.Empty(w.Lines("CONFLICT")));
        Assert.All(all, w => Assert.Empty(w.Lines("REJECTED")));
    }

    public async ValueTask DisposeAsync()
    {
        foreach (var worker in workers) worker.Kill();
        await Stop();
        Http?.Dispose();
        try { Directory.Delete(directory, recursive: true); }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
    }
}

/// <summary>`SimMain` de bench-client como proceso: la conexión y las decisiones son las del mod.</summary>
public sealed class ModWorker(string tokenFile, string stateFile, string terrain)
{
    private const string Variable = "ORCHESTRATOR_MOD_CLASSPATH";
    private readonly ConcurrentQueue<(TimeSpan At, string Line)> lines = new();
    private Process? process;

    /// <summary>Reloj común a todos los procesos de las pruebas.</summary>
    public static Stopwatch Clock { get; } = Stopwatch.StartNew();

    public string StateFile => stateFile;
    public string Output => string.Join("\n", lines.Select(l => $"{l.At.TotalSeconds:F2} {l.Line}"));

    public static void SkipWithoutClasspath() => Assert.SkipWhen(
        string.IsNullOrWhiteSpace(Environment.GetEnvironmentVariable(Variable)), $"Falta {Variable}: ver README");

    public void Start(int port, double secondsPerSector)
    {
        var home = Environment.GetEnvironmentVariable("JAVA_HOME");
        var info = new ProcessStartInfo(string.IsNullOrWhiteSpace(home) ? "java" : Path.Combine(home, "bin", "java"))
        {
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
        };
        foreach (var argument in (string[])
                 [
                     "-Xmx64m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-cp",
                     Environment.GetEnvironmentVariable(Variable)!, "dev.benchclient.sim.SimMain",
                     $"127.0.0.1:{port}", tokenFile, stateFile, terrain,
                     secondsPerSector.ToString(System.Globalization.CultureInfo.InvariantCulture),
                 ])
            info.ArgumentList.Add(argument);
        process = Process.Start(info)!;
        process.OutputDataReceived += (_, e) => Add(e.Data);
        process.ErrorDataReceived += (_, e) => Add(e.Data);
        process.BeginOutputReadLine();
        process.BeginErrorReadLine();

        void Add(string? line)
        {
            if (line is not null) lines.Enqueue((Clock.Elapsed, line));
        }
    }

    public List<(TimeSpan At, string Line)> Lines(string prefix) =>
        lines.Where(l => l.Line.StartsWith(prefix, StringComparison.Ordinal)).ToList();

    /// <summary>Espera a que haya <paramref name="count"/> líneas que empiecen así y devuelve la última de ellas.</summary>
    public async Task<(TimeSpan At, string Line)> Wait(string prefix, int count = 1, int seconds = 30)
    {
        var waited = Stopwatch.StartNew();
        while (true)
        {
            var found = Lines(prefix);
            if (found.Count >= count) return found[count - 1];
            Assert.True(waited.Elapsed < TimeSpan.FromSeconds(seconds), $"no apareció «{prefix}» ({count}):\n{Output}");
            await Task.Delay(20);
        }
    }

    /// <summary>Lo mata sin avisar, como un juego que se cierra.</summary>
    public void Kill()
    {
        if (process is null) return;
        if (!process.HasExited) process.Kill(entireProcessTree: true);
        process.WaitForExit(10_000);
        process.Dispose();
        process = null;
    }
}

/// <summary>Intermediario TCP en 127.0.0.1 entre el mod y el servicio.</summary>
public sealed class Proxy : IAsyncDisposable
{
    private readonly TcpListener listener = new(IPAddress.Loopback, 0);
    private readonly CancellationTokenSource stop = new();
    private readonly ConcurrentBag<TcpClient> open = [];
    private readonly int target;
    private volatile bool cut;
    private int repeated;

    /// <summary>Lo que dice el servicio se pierde.</summary>
    public volatile bool MuteServer;
    /// <summary>Lo que dice el worker se pierde.</summary>
    public volatile bool MuteWorker;
    /// <summary>Cada mensaje del worker llega dos veces.</summary>
    public bool Duplicate { get; init; }

    public int Port => ((IPEndPoint)listener.LocalEndpoint).Port;
    public int Repeated => repeated;

    public Proxy(int target)
    {
        this.target = target;
        listener.Start();
        _ = Accept();
    }

    public void Cut()
    {
        cut = true;
        foreach (var client in open) client.Close();
    }

    public void Restore() => cut = false;

    private async Task Accept()
    {
        try
        {
            while (true)
            {
                var client = await listener.AcceptTcpClientAsync(stop.Token);
                if (cut) client.Close();
                else _ = Serve(client);
            }
        }
        catch (Exception e) when (e is OperationCanceledException or SocketException or ObjectDisposedException)
        {
        }
    }

    private async Task Serve(TcpClient client)
    {
        var server = new TcpClient();
        open.Add(client);
        open.Add(server);
        try
        {
            await server.ConnectAsync(IPAddress.Loopback, target, stop.Token);
            var up = Duplicate ? Frames(client.GetStream(), server.GetStream()) : Copy(client.GetStream(), server.GetStream(), () => MuteWorker);
            var down = Copy(server.GetStream(), client.GetStream(), () => MuteServer);
            await Task.WhenAny(up, down);
        }
        catch (Exception e) when (e is IOException or SocketException or ObjectDisposedException or OperationCanceledException or InvalidOperationException)
        {
        }
        finally
        {
            client.Close();
            server.Close();
        }
    }

    private async Task Copy(Stream from, Stream to, Func<bool> mute)
    {
        var buffer = new byte[16 * 1024];
        try
        {
            int read;
            while ((read = await from.ReadAsync(buffer, stop.Token)) > 0)
                if (!mute())
                    await to.WriteAsync(buffer.AsMemory(0, read), stop.Token);
        }
        catch (Exception e) when (e is IOException or ObjectDisposedException or OperationCanceledException)
        {
        }
    }

    /// <summary>Sigue los marcos WebSocket del worker para repetir enteros los de texto, menos el registro.</summary>
    private async Task Frames(Stream from, Stream to)
    {
        try
        {
            var head = new List<byte>();
            var one = new byte[1];
            while (!Encoding.ASCII.GetString([.. head]).EndsWith("\r\n\r\n", StringComparison.Ordinal))
            {
                await from.ReadExactlyAsync(one, stop.Token);
                head.Add(one[0]);
            }
            await to.WriteAsync(head.ToArray(), stop.Token);
            var texts = 0;
            while (true)
            {
                var frame = new List<byte>();
                async Task<byte[]> Take(int count)
                {
                    var bytes = new byte[count];
                    await from.ReadExactlyAsync(bytes, stop.Token);
                    frame.AddRange(bytes);
                    return bytes;
                }

                var start = await Take(2);
                long length = start[1] & 0x7F;
                if (length == 126) length = System.Buffers.Binary.BinaryPrimitives.ReadUInt16BigEndian(await Take(2));
                else if (length == 127) length = System.Buffers.Binary.BinaryPrimitives.ReadInt64BigEndian(await Take(8));
                await Take((int)length + ((start[1] & 0x80) != 0 ? 4 : 0));
                var bytes = frame.ToArray();
                await to.WriteAsync(bytes, stop.Token);
                if ((start[0] & 0x8F) == 0x81 && ++texts > 1)
                {
                    await to.WriteAsync(bytes, stop.Token);
                    Interlocked.Increment(ref repeated);
                }
            }
        }
        catch (Exception e) when (e is IOException or ObjectDisposedException or OperationCanceledException)
        {
        }
    }

    public async ValueTask DisposeAsync()
    {
        await stop.CancelAsync();
        listener.Stop();
        foreach (var client in open) client.Close();
    }
}
