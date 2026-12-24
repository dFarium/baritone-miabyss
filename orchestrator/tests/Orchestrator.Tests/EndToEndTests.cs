using System.Net;
using System.Net.Http.Json;
using System.Net.WebSockets;
using System.Text;
using Microsoft.AspNetCore.Builder;
using Microsoft.Extensions.Logging;

namespace Orchestrator.Tests;

/// <summary>El servicio real en un puerto libre, con su API y sus WebSocket.</summary>
public sealed class Service : IAsyncDisposable
{
    public FakeClock Clock { get; } = new();
    public HttpClient Http { get; private set; } = null!;
    public Uri Address { get; private set; } = null!;
    public Uri Socket => new($"ws://127.0.0.1:{Address.Port}/ws/worker");
    public List<SimWorker> Workers { get; } = [];
    private WebApplication? app;
    private string connectionString = "";
    private IReadOnlyList<string> allowedOrigins = [];

    public static async Task<Service> Create(PostgresCluster cluster, params string[] allowedOrigins)
    {
        var service = new Service { connectionString = await cluster.NewDatabase(), allowedOrigins = allowedOrigins };
        await service.Start(0);
        return service;
    }

    public async Task Start(int port)
    {
        app = await OrchestratorApp.Build(new OrchestratorOptions
        {
            ConnectionString = connectionString,
            Port = port,
            AllowedOrigins = allowedOrigins,
            SweepInterval = TimeSpan.FromMilliseconds(20),
        }, Clock, LogLevel.None);
        await app.StartAsync();
        Address = new Uri(app.Urls.Single());
        Http?.Dispose();
        Http = new HttpClient { BaseAddress = Address, Timeout = TimeSpan.FromSeconds(20) };
    }

    public async Task Stop()
    {
        if (app is null) return;
        await app.StopAsync();
        await app.DisposeAsync();
        app = null;
    }

    public async Task<T> Post<T>(string path, object? body = null)
    {
        var response = await Http.PostAsJsonAsync(path, body ?? new { });
        Assert.True(response.IsSuccessStatusCode, $"{path}: {(int)response.StatusCode} {await response.Content.ReadAsStringAsync()}");
        return (await response.Content.ReadFromJsonAsync<T>())!;
    }

    public Task<ProjectView> Project(long id) => Http.GetFromJsonAsync<ProjectView>($"/projects/{id}")!;

    public async Task<long> StartProject(int workers, CreateProjectRequest request)
    {
        for (var i = 1; i <= workers; i++)
        {
            var created = await Post<CreatedWorker>("/workers", new CreateWorkerRequest($"w{i}"));
            var worker = new SimWorker(created.Name, created.Token, Clock);
            Workers.Add(worker);
            await worker.Connect(Socket);
        }
        var project = await Post<ProjectView>("/projects", request);
        await Post<ProjectView>($"/projects/{project.Id}/start");
        return project.Id;
    }

    /// <summary>Un segundo de reloj: cada worker hace lo suyo y nunca hay dos excavando el mismo sector.</summary>
    public async Task Tick()
    {
        foreach (var worker in Workers) await worker.Step();
        var places = Workers.Where(w => w.Mining).Select(w => w.Held!.Place).ToList();
        Assert.Equal(places.Count, places.Distinct().Count());
        Clock.Advance(1);
    }

    public async Task<ProjectView> RunToCompletion(long project)
    {
        for (var second = 0; second < 300; second++)
        {
            await Tick();
            var view = await Project(project);
            // Nadie trabaja en un piso sin que los anteriores estén cerrados.
            foreach (var worker in Workers.Where(w => w.Mining))
                Assert.All(view.Layers.Take(worker.Held!.Task.Layer), l => Assert.Equal("verified", l.Status));
            if (view.Status == "completed") return view;
        }
        Assert.Fail("el proyecto no termina");
        return null!;
    }

    public async ValueTask DisposeAsync()
    {
        foreach (var worker in Workers) await worker.DisposeAsync();
        await Stop();
        Http.Dispose();
    }
}

public class EndToEndTests(PostgresCluster cluster)
{
    [Fact]
    public async Task EightSimulatedWorkers_CompleteTheProject()
    {
        await using var service = await Service.Create(cluster);
        var id = await service.StartProject(8, Rig.SmallArea());
        service.Workers[0].StepsPerSector = 12; // uno lento

        var view = await service.RunToCompletion(id);

        Assert.All(view.Layers.SelectMany(l => l.Sectors), s => Assert.Equal(("verified", 2), (s.Status, s.Generation)));
        Assert.All(service.Workers, w => Assert.Empty(w.Rejections));
        Assert.All(service.Workers, w => Assert.Equal(0, w.SelfStops));
        Assert.All(service.Workers, w => Assert.NotEmpty(w.Received));
        var listed = await service.Http.GetFromJsonAsync<List<WorkerView>>("/workers");
        Assert.All(listed!, w => Assert.True(w.Connected && w.AssignmentId is null));
    }

    [Theory]
    [InlineData(8, 1)]   // vuelve antes del plazo: cada uno retoma lo suyo
    [InlineData(30, 2)]  // vuelve tarde: los sectores se reparten de nuevo
    public async Task OrchestratorRestart_LosesAndDoublesNothing(int downSeconds, int generationAfter)
    {
        await using var service = await Service.Create(cluster);
        var id = await service.StartProject(8, Rig.SmallArea());
        foreach (var worker in service.Workers) worker.StepsPerSector = 6;
        for (var second = 0; second < 3; second++) await service.Tick();
        Assert.All(service.Workers, w => Assert.True(w.Mining));
        var interrupted = service.Workers.Select(w => w.Held!).ToList();

        var port = service.Address.Port;
        await service.Stop();
        for (var second = 0; second < downSeconds; second++) await service.Tick();
        Assert.All(service.Workers, w => Assert.False(w.Mining));
        Assert.All(service.Workers, w => Assert.Equal(1, w.SelfStops));

        await service.Start(port);
        foreach (var worker in service.Workers) await worker.Connect(service.Socket);
        var view = await service.RunToCompletion(id);

        Assert.All(view.Layers.SelectMany(l => l.Sectors), s => Assert.Equal("verified", s.Status));
        foreach (var held in interrupted)
        {
            var sector = view.Layers[held.Place.Layer].Sectors.Single(s => s.Ix == held.Place.Ix && s.Iz == held.Place.Iz);
            // Una asignación de excavación y otra de repaso, más la repetida si venció el plazo.
            Assert.Equal(generationAfter + 1, sector.Generation);
        }
    }

    [Fact]
    public async Task OrchestratorDownPastTheDeadline_KeepsWhatWasFinishedBeforeIt()
    {
        await using var service = await Service.Create(cluster);
        var id = await service.StartProject(8, Rig.SmallArea());
        foreach (var worker in service.Workers) worker.StepsPerSector = 1000;
        for (var second = 0; second < 3; second++) await service.Tick();
        Assert.All(service.Workers, w => Assert.True(w.Mining));
        var finished = service.Workers.Select(w => w.Held!).ToList();

        // Terminan justo cuando el orquestador ya no responde.
        var port = service.Address.Port;
        await service.Stop();
        foreach (var worker in service.Workers) worker.StepsPerSector = 1;
        for (var second = 0; second < 30; second++) await service.Tick();

        await service.Start(port);
        // Los plazos vencidos se liberan antes de que vuelva nadie.
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        while ((await service.Project(id)).Layers[0].Sectors.Any(s => s.WorkerId is not null))
            await Task.Delay(20, timeout.Token);
        foreach (var worker in service.Workers)
        {
            worker.StepsPerSector = 3;
            await worker.Connect(service.Socket);
        }

        var first = (await service.Project(id)).Layers[0];
        Assert.All(first.Sectors, s => Assert.Equal(("mined", 1), (s.Status, s.Generation)));
        var view = await service.RunToCompletion(id);
        Assert.All(view.Layers.SelectMany(l => l.Sectors), s => Assert.Equal(("verified", 2), (s.Status, s.Generation)));
        Assert.All(service.Workers, w => Assert.Empty(w.Rejections));
        Assert.All(finished, h => Assert.Contains(h, service.Workers.SelectMany(w => w.Received)));
    }

    [Fact]
    public async Task ReconnectPastTheDeadline_DeliversBeforeReceivingWork()
    {
        await using var service = await Service.Create(cluster);
        var id = await service.StartProject(1, Rig.SmallArea());
        var worker = service.Workers[0];
        await service.Tick();
        var held = worker.Held!;
        await worker.Drop();
        worker.FinishOffline();
        service.Clock.Advance(30);
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        while ((await service.Project(id)).Layers[0].Sectors.Any(s => s.WorkerId is not null))
            await Task.Delay(20, timeout.Token);

        await worker.Connect(service.Socket);

        Assert.Empty(worker.Rejections);
        var sector = (await service.Project(id)).Layers[0].Sectors.Single(s => s.Ix == held.Place.Ix && s.Iz == held.Place.Iz);
        Assert.Equal(("mined", 1), (sector.Status, sector.Generation));
        await service.RunToCompletion(id);
    }

    [Fact]
    public async Task UnacknowledgedCommand_IsSentAgainWithTheSameId()
    {
        await using var service = await Service.Create(cluster);
        var id = await service.StartProject(2, Rig.SmallArea());
        var (deaf, normal) = (service.Workers[0], service.Workers[1]);
        deaf.AcknowledgesCommands = false;
        await service.Post<ProjectView>($"/projects/{id}/pause");

        await Until(() => deaf.Commands.Count >= 3);
        Assert.Single(deaf.Commands.Distinct());
        Assert.Single(normal.Commands);

        deaf.AcknowledgesCommands = true;
        var before = deaf.Commands.Count;
        await Until(() => deaf.Commands.Count > before);
        var after = deaf.Commands.Count;
        for (var second = 0; second < 20; second++) await service.Tick();
        // Puede quedar una repetición en camino; después, nada.
        Assert.InRange(deaf.Commands.Count, after, after + 1);

        async Task Until(Func<bool> condition)
        {
            for (var second = 0; second < 200 && !condition(); second++)
            {
                await service.Tick();
                await Task.Delay(30); // el reenvío lo dispara el temporizador real del servicio
            }
            Assert.True(condition());
        }
    }

    [Fact]
    public async Task Browsers_AndForeignHostNames_AreRejected()
    {
        await using var service = await Service.Create(cluster, "http://127.0.0.1:5173");
        var created = await service.Post<CreatedWorker>("/workers", new CreateWorkerRequest("w1"));
        var project = await service.Post<ProjectView>("/projects", Rig.SmallArea());

        async Task<HttpStatusCode> Status(HttpMethod method, string path, string? origin = null, string? host = null)
        {
            using var request = new HttpRequestMessage(method, path);
            if (origin is not null) request.Headers.Add("Origin", origin);
            if (host is not null) request.Headers.Host = host;
            return (await service.Http.SendAsync(request)).StatusCode;
        }

        foreach (var origin in new[] { "http://evil.example", "null", "http://localhost:3000" })
            Assert.Equal(HttpStatusCode.Forbidden, await Status(HttpMethod.Post, $"/projects/{project.Id}/start", origin));
        Assert.Equal(HttpStatusCode.Forbidden, await Status(HttpMethod.Get, "/workers", "http://evil.example"));
        foreach (var host in new[] { "evil.example", "127.0.0.1.evil.example", "192.168.1.10:80" })
            Assert.Equal(HttpStatusCode.BadRequest, await Status(HttpMethod.Post, $"/projects/{project.Id}/start", host: host));
        Assert.Equal("created", (await service.Project(project.Id)).Status);

        Assert.Equal(HttpStatusCode.OK, await Status(HttpMethod.Get, "/workers", host: $"localhost:{service.Address.Port}"));
        Assert.Equal(HttpStatusCode.OK, await Status(HttpMethod.Get, "/workers", "http://127.0.0.1:5173"));

        using var socket = new ClientWebSocket();
        socket.Options.SetRequestHeader("Authorization", "Bearer " + created.Token);
        socket.Options.SetRequestHeader("Origin", "http://evil.example");
        socket.Options.CollectHttpResponseDetails = true;
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        await Assert.ThrowsAsync<WebSocketException>(() => socket.ConnectAsync(service.Socket, timeout.Token));
        Assert.Equal(HttpStatusCode.Forbidden, socket.HttpStatusCode);
    }

    [Fact]
    public async Task WorkerThatNeverReturns_ItsSectorIsDoneByAnother()
    {
        await using var service = await Service.Create(cluster);
        var id = await service.StartProject(3, Rig.SmallArea());
        await service.Tick();
        var gone = service.Workers[0];
        var lost = gone.Held!;
        await gone.Drop();
        service.Workers.Remove(gone);

        var view = await service.RunToCompletion(id);

        Assert.Contains(service.Workers.SelectMany(w => w.Received),
            h => h.Place == lost.Place && h.Generation == lost.Generation + 1);
        Assert.Equal("completed", view.Status);
        await gone.DisposeAsync();
    }

    [Fact]
    public async Task PauseAndConfiguration_ReachTheWorkers()
    {
        await using var service = await Service.Create(cluster);
        var id = await service.StartProject(2, Rig.SmallArea());
        await service.Tick();
        await service.Post<ProjectView>($"/projects/{id}/pause");
        var response = await service.Http.PutAsJsonAsync($"/projects/{id}/config", new UpdateConfigRequest(MaxBlocksPerSecond: 7.5));
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);

        for (var second = 0; second < 20; second++) await service.Tick();
        Assert.All(service.Workers, w => Assert.False(w.Mining));
        Assert.All(service.Workers, w => Assert.Equal(7.5, w.Config!.MaxBlocksPerSecond));
        Assert.All(service.Workers, w => Assert.Single(w.Received)); // conservan su sector, sin recibir más

        await service.Post<ProjectView>($"/projects/{id}/resume");
        await service.RunToCompletion(id);
    }

    [Fact]
    public async Task Connection_RejectsBadCredentialAndVersion_AndKeepsOnlyTheNewest()
    {
        await using var service = await Service.Create(cluster);
        var created = await service.Post<CreatedWorker>("/workers", new CreateWorkerRequest("w1"));
        const string register = """{"v":1,"id":"a","seq":1,"type":"WorkerRegistered","body":{"clientVersion":"x"}}""";

        Assert.Equal("invalid_credential", await CloseReason("nada", register));
        Assert.Equal("unsupported_version", await CloseReason(created.Token, register.Replace("\"v\":1", "\"v\":2")));
        Assert.Equal("invalid_message", await CloseReason(created.Token, "{esto no"));
        Assert.Equal("expected_registration", await CloseReason(created.Token, register.Replace("WorkerRegistered", "Heartbeat")));
        Assert.Equal("message_too_big", await CloseReason(created.Token, new string(' ', 70_000)));

        await using var first = new SimWorker("w1", created.Token, service.Clock);
        await using var second = new SimWorker("w1", created.Token, service.Clock);
        await first.Connect(service.Socket);
        await second.Connect(service.Socket);
        Assert.Null(await first.Send("Heartbeat", new HeartbeatBody(), null));
        Assert.Equal("ok", (await second.Send("Heartbeat", new HeartbeatBody(), null))!.Status);

        async Task<string?> CloseReason(string token, string message)
        {
            using var socket = new ClientWebSocket();
            socket.Options.SetRequestHeader("Authorization", "Bearer " + token);
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(10));
            await socket.ConnectAsync(service.Socket, timeout.Token);
            try
            {
                await socket.SendAsync(Encoding.UTF8.GetBytes(message), WebSocketMessageType.Text, true, timeout.Token);
            }
            catch (WebSocketException)
            {
                // La credencial mala puede cerrar antes de que salga el mensaje.
            }
            var result = await socket.ReceiveAsync(new byte[1024].AsMemory(), timeout.Token);
            Assert.Equal(WebSocketMessageType.Close, result.MessageType);
            return socket.CloseStatusDescription;
        }
    }
}
