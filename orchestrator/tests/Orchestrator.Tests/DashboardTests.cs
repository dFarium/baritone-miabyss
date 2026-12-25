using System.Diagnostics;
using System.Net;
using System.Net.Http.Json;
using System.Net.WebSockets;
using System.Threading.Channels;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.SignalR.Client;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Logging;

namespace Orchestrator.Tests;

/// <summary>Hub, origen propio y ajeno, archivos estáticos y los datos que se muestran.</summary>
public class DashboardTests(PostgresCluster cluster)
{
    private sealed class Host : IAsyncDisposable
    {
        public WebApplication App { get; private set; } = null!;
        public HttpClient Http { get; private set; } = null!;
        public Uri Address { get; private set; } = null!;
        public FakeClock Clock { get; } = new();
        private OrchestratorOptions options = null!;

        public static async Task<Host> Start(PostgresCluster cluster, TimeSpan? interval = null, string? dashboard = null)
        {
            var host = new Host
            {
                options = new OrchestratorOptions
                {
                    ConnectionString = await cluster.NewDatabase(),
                    Port = 0,
                    SweepInterval = TimeSpan.FromMilliseconds(20),
                    DashboardInterval = interval ?? TimeSpan.FromMilliseconds(100),
                    DashboardPath = dashboard,
                },
            };
            await host.Restart();
            return host;
        }

        /// <summary>La primera vez elige puerto; después lo conserva.</summary>
        public async Task Restart()
        {
            if (App is not null)
            {
                await App.StopAsync();
                await App.DisposeAsync();
                options = options with { Port = Address.Port };
            }
            App = await OrchestratorApp.Build(options, Clock, LogLevel.None);
            await App.StartAsync();
            Address = new Uri(App.Urls.Single());
            Http?.Dispose();
            Http = new HttpClient { BaseAddress = Address, Timeout = TimeSpan.FromSeconds(20) };
        }

        public int Reads => App.Services.GetRequiredService<DashboardBroadcaster>().Reads;

        public async Task<T> Post<T>(string path, object? body = null)
        {
            var response = await Http.PostAsJsonAsync(path, body ?? new { });
            Assert.True(response.IsSuccessStatusCode, $"{path}: {(int)response.StatusCode}");
            return (await response.Content.ReadFromJsonAsync<T>())!;
        }

        public async ValueTask DisposeAsync()
        {
            Http.Dispose();
            await App.StopAsync();
            await App.DisposeAsync();
        }
    }

    private sealed class Browser : IAsyncDisposable
    {
        private readonly Channel<DashboardState> states = Channel.CreateUnbounded<DashboardState>();
        private readonly Stopwatch clock = Stopwatch.StartNew();
        public HubConnection Connection { get; private set; } = null!;
        public List<TimeSpan> Arrivals { get; } = [];

        public static async Task<Browser> Open(Host host)
        {
            var browser = new Browser();
            var origin = host.Address.GetLeftPart(UriPartial.Authority);
            browser.Connection = new HubConnectionBuilder()
                .WithUrl(new Uri(host.Address, "/hub/dashboard"), o => o.Headers["Origin"] = origin)
                .WithAutomaticReconnect(Enumerable.Repeat(TimeSpan.FromMilliseconds(100), 100).ToArray())
                .Build();
            browser.Connection.On<DashboardState>(DashboardBroadcaster.StateMessage, state =>
            {
                lock (browser.Arrivals) browser.Arrivals.Add(browser.clock.Elapsed);
                browser.states.Writer.TryWrite(state);
            });
            await browser.Connection.StartAsync();
            return browser;
        }

        public async Task<DashboardState> Until(Func<DashboardState, bool> condition)
        {
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
            while (true)
            {
                var state = await states.Reader.ReadAsync(timeout.Token);
                if (condition(state)) return state;
            }
        }

        public void Forget()
        {
            while (states.Reader.TryRead(out _)) { }
        }

        public ValueTask DisposeAsync() => Connection.DisposeAsync();
    }

    [Fact]
    public async Task Hub_SendsTheFullStateOnConnectAndAfterEveryChange()
    {
        await using var host = await Host.Start(cluster);
        await using var browser = await Browser.Open(host);
        var empty = await browser.Until(_ => true);
        Assert.Null(empty.Project);
        Assert.Empty(empty.Workers);

        var created = await host.Post<CreatedWorker>("/workers", new CreateWorkerRequest("w1"));
        var listed = await browser.Until(s => s.Workers.Count == 1);
        Assert.Equal((false, (string?)null, (string?)null), (listed.Workers[0].Connected, listed.Workers[0].State, listed.Workers[0].Task));

        var project = await host.Post<ProjectView>("/projects", Rig.SmallArea());
        var fresh = await browser.Until(s => s.Project is not null);
        Assert.Equal(("created", 24576L, 0L, 24), (fresh.Project!.Status, fresh.Project.Progress.TotalBlocks,
            fresh.Project.Progress.ClearedBlocks, fresh.Project.Layers.Sum(l => l.Sectors.Count)));

        await using var worker = new SimWorker("w1", created.Token, host.Clock);
        await worker.Connect(new Uri($"ws://127.0.0.1:{host.Address.Port}/ws/worker"));
        await browser.Until(s => s.Workers[0].Connected);

        await host.Post<ProjectView>($"/projects/{project.Id}/start");
        var working = await browser.Until(s => s.Workers[0].Sector is not null);
        Assert.Equal(("running", "mine", 0, new SectorRef(0, 0), 1280), (working.Project!.Status, working.Workers[0].Task,
            working.Workers[0].Layer, working.Workers[0].Sector, working.Workers[0].SectorBlocks));
        Assert.Equal(created.Id, working.Project.Layers[0].Sectors[0].WorkerId);

        (await host.Http.PutAsJsonAsync($"/projects/{project.Id}/config",
            new UpdateConfigRequest(ActiveWorkers: 3, MaxBlocksPerSecond: 12))).EnsureSuccessStatusCode();
        await browser.Until(s => s.Project!.Config is { ActiveWorkers: 3, MaxBlocksPerSecond: 12, Revision: 2 });

        foreach (var (action, status) in new[] { ("pause", "paused"), ("resume", "running"), ("stop", "stopped") })
        {
            await host.Post<ProjectView>($"/projects/{project.Id}/{action}");
            await browser.Until(s => s.Project!.Status == status);
        }

        var hurt = new WorkerStatus(new Position(1, 2, 3), 7, 18, 30);
        await worker.Send("Heartbeat", new HeartbeatBody(hurt), null);
        await browser.Until(s => s.Workers[0].Status == hurt);

        await worker.Drop();
        var gone = await browser.Until(s => !s.Workers[0].Connected &&
                                            s.Alerts.Any(a => a.Kind == "worker_disconnected" && a.WorkerId == created.Id));
        Assert.Null(gone.Workers[0].State);
        Assert.Null(gone.Workers[0].Status);

        // Quien llega después recibe el estado completo aunque nada cambie.
        await using var late = await Browser.Open(host);
        Assert.Equal("stopped", (await late.Until(_ => true)).Project!.Status);
        var list = await host.Http.GetFromJsonAsync<List<ProjectSummary>>("/projects");
        Assert.Equal((project.Id, "prueba", "stopped"), (list![0].Id, list[0].Name, list[0].Status));
    }

    [Fact]
    public async Task Hub_ReadsOnceASecondForEverybodyAndNeverWithoutBrowsers()
    {
        await using var host = await Host.Start(cluster, TimeSpan.FromSeconds(1));
        await Task.Delay(300);
        Assert.Equal(0, host.Reads);

        var browsers = new List<Browser>();
        for (var i = 0; i < 3; i++) browsers.Add(await Browser.Open(host));
        var time = Stopwatch.StartNew();
        for (var i = 0; time.Elapsed < TimeSpan.FromSeconds(3.2); i++)
        {
            await host.Post<CreatedWorker>("/workers", new CreateWorkerRequest($"w{i}"));
            await Task.Delay(100);
        }
        var seconds = time.Elapsed.TotalSeconds;
        var reads = host.Reads;

        Assert.InRange(reads, 3, (int)seconds + 2);
        foreach (var browser in browsers)
        {
            List<TimeSpan> arrivals;
            lock (browser.Arrivals) arrivals = [.. browser.Arrivals];
            Assert.InRange(arrivals.Count, 3, (int)seconds + 2);
            Assert.All(arrivals.Zip(arrivals.Skip(1)), pair => Assert.True(pair.Second - pair.First > TimeSpan.FromSeconds(0.8),
                $"dos envíos separados por {pair.Second - pair.First}"));
            await browser.DisposeAsync();
        }

        await Task.Delay(1500);
        var idle = host.Reads;
        await host.Post<CreatedWorker>("/workers", new CreateWorkerRequest("otro"));
        await Task.Delay(1500);
        Assert.Equal(idle, host.Reads);
    }

    [Fact]
    public async Task Hub_ReconnectsAfterTheOrchestratorRestarts()
    {
        await using var host = await Host.Start(cluster);
        await host.Post<ProjectView>("/projects", Rig.SmallArea());
        await using var browser = await Browser.Open(host);
        await browser.Until(s => s.Project is not null);

        var lost = new TaskCompletionSource();
        browser.Connection.Reconnecting += _ =>
        {
            lost.TrySetResult();
            return Task.CompletedTask;
        };
        var restart = host.Restart();
        await lost.Task.WaitAsync(TimeSpan.FromSeconds(10));
        browser.Forget();
        await restart;

        Assert.Equal("prueba", (await browser.Until(_ => true)).Project!.Name);
    }

    [Fact]
    public async Task Origin_OnlyTheServedPageIsAccepted()
    {
        await using var host = await Host.Start(cluster);
        var port = host.Address.Port;

        async Task<HttpStatusCode> Negotiate(string host_, string origin)
        {
            using var request = new HttpRequestMessage(HttpMethod.Post, "/hub/dashboard/negotiate?negotiateVersion=1");
            request.Headers.Host = host_;
            request.Headers.Add("Origin", origin);
            return (await host.Http.SendAsync(request)).StatusCode;
        }

        foreach (var name in new[] { "127.0.0.1", "localhost" })
            Assert.Equal(HttpStatusCode.OK, await Negotiate($"{name}:{port}", $"http://{name}:{port}"));

        foreach (var (name, origin) in new[]
                 {
                     ($"127.0.0.1:{port}", "http://evil.example"),
                     ($"127.0.0.1:{port}", "null"),
                     ($"127.0.0.1:{port}", "http://127.0.0.1:5173"),
                     ($"127.0.0.1:{port}", $"http://localhost:{port}"),
                     ($"127.0.0.1:{port}", $"https://127.0.0.1:{port}"),
                     // Coincide con el Host, pero ese no es el puerto propio.
                     ("localhost:5173", "http://localhost:5173"),
                 })
            Assert.Equal(HttpStatusCode.Forbidden, await Negotiate(name, origin));

        foreach (var path in new[] { "/hub/dashboard", "/ws/worker" })
        {
            using var socket = new ClientWebSocket();
            socket.Options.SetRequestHeader("Origin", "http://evil.example");
            socket.Options.CollectHttpResponseDetails = true;
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
            await Assert.ThrowsAsync<WebSocketException>(() => socket.ConnectAsync(new Uri($"ws://127.0.0.1:{port}{path}"), timeout.Token));
            Assert.Equal(HttpStatusCode.Forbidden, socket.HttpStatusCode);
        }
    }

    [Fact]
    public async Task StaticFiles_AreServedWhenBuiltAndExplainedWhenNot()
    {
        var folder = Directory.CreateTempSubdirectory("orch-dist-");
        try
        {
            await File.WriteAllTextAsync(Path.Combine(folder.FullName, "index.html"), "<title>panel</title>");
            Directory.CreateDirectory(Path.Combine(folder.FullName, "assets"));
            await File.WriteAllTextAsync(Path.Combine(folder.FullName, "assets", "a.js"), "1");

            await using (var built = await Host.Start(cluster, dashboard: folder.FullName))
            {
                Assert.Contains("<title>panel</title>", await built.Http.GetStringAsync("/"));
                var script = await built.Http.GetAsync("/assets/a.js");
                Assert.Equal("text/javascript", script.Content.Headers.ContentType!.MediaType);
                Assert.Empty((await built.Http.GetFromJsonAsync<List<ProjectSummary>>("/projects"))!);
            }

            await using var missing = await Host.Start(cluster, dashboard: Path.Combine(folder.FullName, "no-existe"));
            Assert.Contains("npm run build", await missing.Http.GetStringAsync("/"));
            Assert.Empty((await missing.Http.GetFromJsonAsync<List<ProjectSummary>>("/projects"))!);
        }
        finally
        {
            folder.Delete(recursive: true);
        }
    }

    [Fact]
    public async Task Progress_ShowsClearedVolumeAndEstimatesOnlyWithAKnownRate()
    {
        await using var rig = await Rig.Create(cluster, 2);
        async Task<DashboardProject> Read() => (await rig.Engine.Dashboard(rig.Workers.ToHashSet())).Project!;

        await rig.Dispatch();
        rig.Clock.Advance(5);
        await rig.Send(rig.Workers[0], "TaskProgress", new TaskProgressBody(640), rig.Held[rig.Workers[0]]);
        var early = await Read();
        Assert.Equal((640L, 24576L, 0), (early.Progress.ClearedBlocks, early.Progress.TotalBlocks, early.Progress.OpenLayer));
        Assert.Null(early.Progress.BlocksPerSecond); // con 5 s no se sabe el ritmo
        Assert.Null(early.Progress.RemainingSeconds);

        rig.Clock.Advance(20);
        await rig.CompleteAll();
        var later = (await Read()).Progress;
        // Dos sectores de 1280 en 25 s; los 640 informados antes no se cuentan dos veces.
        Assert.Equal((2560L, 102.4, 215.0), (later.ClearedBlocks, later.BlocksPerSecond!.Value, later.RemainingSeconds!.Value));

        await rig.Engine.ChangeStatus(rig.Project, "pause");
        var paused = (await Read()).Progress;
        Assert.Equal((2560L, null, null), (paused.ClearedBlocks, paused.BlocksPerSecond, paused.RemainingSeconds));

        // Recién reanudado tampoco: el tiempo en pausa no cuenta como lento.
        await rig.Engine.ChangeStatus(rig.Project, "resume");
        rig.Clock.Advance(5);
        Assert.Null((await Read()).Progress.BlocksPerSecond);
    }

    [Fact]
    public async Task Status_IsKeptOnlyInMemoryAndOnlyWhileConnected()
    {
        await using var rig = await Rig.Create(cluster, 1, Rig.Grid(1, 1));
        var worker = rig.Workers[0];
        var status = new WorkerStatus(new Position(1, 2, 3), 20, 18, 30, PickDurability: 60);
        Task<Reply> Beat(WorkerStatus? value) => rig.Send(worker, "Heartbeat", new HeartbeatBody(value));
        async Task<WorkerStatus?> Shown(bool connected = true) =>
            (await rig.Engine.Dashboard(connected ? new HashSet<long> { worker } : [])).Workers[0].Status;

        Assert.Equal(Reply.Ok, await Beat(status));
        Assert.Equal(status, await Shown());
        Assert.Null(await Shown(connected: false));
        // Un latido sin estado no borra el anterior.
        Assert.Equal(Reply.Ok, await Beat(null));
        Assert.Equal(status, await Shown());

        foreach (var bad in new[]
                 {
                     status with { Health = 21 }, status with { Food = -1 }, status with { FreeSlots = 37 },
                     status with { PickDurability = 101 }, status with { HasteSeconds = -1 },
                     status with { PackFreeSlots = 973 },
                 })
            Assert.Equal(Reply.Rejected("invalid_message"), await Beat(bad));
        Assert.Equal(status, await Shown());

        // Otra conexión empieza sin datos, y un reinicio los pierde hasta el siguiente latido.
        await rig.Register(worker);
        Assert.Null(await Shown());
        await Beat(status);
        rig.Restart();
        Assert.Null(await Shown());
        await Beat(status);
        Assert.Equal(status, await Shown());
    }

    [Fact]
    public async Task Alerts_ShowAWorkerWaitingForTheOperatorOncePerEpisode()
    {
        await using var rig = await Rig.Create(cluster, 1, Rig.Grid(1, 1));
        var worker = rig.Workers[0];
        Task<Reply> Report(string state) => rig.Send(worker, "WorkerStateChanged", new WorkerStateChangedBody(state));

        await Report("WAITING_FOR_OPERATOR");
        await Report("WAITING_FOR_OPERATOR");
        var alert = Assert.Single((await rig.Engine.Dashboard(new HashSet<long>())).Alerts);
        Assert.Equal(("WAITING_FOR_OPERATOR", worker), (alert.Kind, alert.WorkerId));
        Assert.Equal("WAITING_FOR_OPERATOR", Assert.Single((await rig.Engine.GetProject(rig.Project)).Alerts).Kind);

        await Report("DEPOSITING");
        await Report("WAITING_FOR_OPERATOR");
        Assert.Equal(2, (await rig.Engine.Dashboard(new HashSet<long>())).Alerts.Count);
    }

    [Fact]
    public async Task Alerts_IncludeEveryReworkAndExpiredLease()
    {
        await using var rig = await Rig.Create(cluster, 1, Rig.Grid(1, 1));
        await rig.Dispatch();
        await rig.CompleteAll();
        await rig.Dispatch();
        await rig.Complete(rig.Workers[0], clean: false);
        await rig.Dispatch();
        rig.Clock.Advance(16);
        await rig.Engine.Sweep();

        var state = await rig.Engine.Dashboard(new HashSet<long>());
        Assert.Equal(["lease_expired", "rework"], state.Alerts.Select(a => a.Kind));
        Assert.All(state.Alerts, a => Assert.Equal((0, new SectorRef(0, 0)), (a.Layer, a.Sector)));
    }
}
