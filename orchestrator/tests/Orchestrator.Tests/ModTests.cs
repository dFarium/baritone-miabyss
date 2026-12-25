using System.Net.Http.Json;

namespace Orchestrator.Tests;

// El mod (Link, Outbox y AssignedWork) contra el servicio real, sin juego. Se omiten sin ORCHESTRATOR_MOD_CLASSPATH.
// Cada clase corre en paralelo con las demás; dentro de una, una prueba a la vez.

public class ModRunTests(PostgresCluster cluster)
{
    [Fact]
    public async Task TwoModWorkers_CompleteSeveralSectors()
    {
        await using var service = await LiveService.Create(cluster);
        var first = await service.Register("mod1");
        var second = await service.Register("mod2");
        var id = await service.StartProject(2, 2, layers: 2);
        first.Start(service.Port, 1);
        second.Start(service.Port, 1);

        var view = await service.Completed(id);

        LiveService.AssertCleanRun(view, first, second);
        Assert.NotEmpty(first.Lines("COMPLETED"));
        Assert.NotEmpty(second.Lines("COMPLETED"));
        Assert.Equal(16, first.Lines("COMPLETED").Count + second.Lines("COMPLETED").Count);
    }

    [Fact]
    public async Task RepeatedMessages_ChangeNothing()
    {
        await using var service = await LiveService.Create(cluster);
        var worker = await service.Register("mod1");
        var id = await service.StartProject(2, 1);
        await using var proxy = new Proxy(service.Port) { Duplicate = true };
        worker.Start(proxy.Port, 1);

        var view = await service.Completed(id);

        LiveService.AssertCleanRun(view, worker);
        Assert.True(proxy.Repeated >= 8, $"solo se repitieron {proxy.Repeated}");
    }

    [Fact]
    public async Task PauseResumeAndConfigChange_ReachTheMod()
    {
        await using var service = await LiveService.Create(cluster);
        var worker = await service.Register("mod1");
        var id = await service.StartProject(1, 1);
        worker.Start(service.Port, 4);
        await worker.Wait("DIG_START");
        // El estado que el mod pone en el latido llega tal cual al dashboard.
        var limit = DateTime.UtcNow.AddSeconds(10);
        WorkerStatus? status;
        while ((status = (await service.Dashboard()).Workers[0].Status) is null && DateTime.UtcNow < limit)
            await Task.Delay(100);
        Assert.Equal(new WorkerStatus(new Position(1, 2, 3), 20, 18, 30, 0, null, 3, 32, null), status);

        (await service.Http.PutAsJsonAsync($"/projects/{id}/config", new UpdateConfigRequest(MaxBlocksPerSecond: 12.5)))
            .EnsureSuccessStatusCode();
        await worker.Wait("CONFIG 12.5");

        (await service.Http.PostAsync($"/projects/{id}/pause", null)).EnsureSuccessStatusCode();
        var confirmed = await worker.Wait("SEND CommandAcknowledged");
        var stopped = Assert.Single(worker.Lines("DIG_STOP"));
        Assert.True(stopped.At <= confirmed.At);
        await Task.Delay(TimeSpan.FromSeconds(3));
        Assert.Single(worker.Lines("DIG_START"));

        (await service.Http.PostAsync($"/projects/{id}/resume", null)).EnsureSuccessStatusCode();
        var again = await worker.Wait("DIG_START", 2);
        Assert.Equal(worker.Lines("DIG_START")[0].Line, again.Line);
        LiveService.AssertCleanRun(await service.Completed(id), worker);
        Assert.Empty(worker.Lines("SEND WorkerStopped"));
    }
}

public class ModNetworkTests(PostgresCluster cluster)
{
    [Fact]
    public async Task ShortCut_KeepsTheSameAssignment()
    {
        await using var service = await LiveService.Create(cluster);
        var worker = await service.Register("mod1");
        var id = await service.StartProject(1, 1);
        await using var proxy = new Proxy(service.Port);
        worker.Start(proxy.Port, 6);
        await worker.Wait("DIG_START");

        proxy.Cut();
        await Task.Delay(TimeSpan.FromSeconds(2.5));
        proxy.Restore();
        await worker.Wait("WELCOME", 2);

        LiveService.AssertCleanRun(await service.Completed(id), worker);
        Assert.Empty(worker.Lines("DIG_STOP"));
        Assert.Empty(worker.Lines("SEND WorkerStopped"));
    }

    /// <param name="bothWays">Falso: solo se pierden las confirmaciones. Verdadero: el enlace entero.</param>
    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task MuteConnection_StopsBeforeSevenSecondsAndNobodyElseDigsMeanwhile(bool bothWays)
    {
        await using var service = await LiveService.Create(cluster);
        var other = await service.Register("mod2"); // con el id menor: es quien recibe el sector al quedar libre
        var mute = await service.Register("mod1");
        var id = await service.StartProject(1, 1);
        await using var proxy = new Proxy(service.Port);
        mute.Start(proxy.Port, 30);
        await mute.Wait("DIG_START");
        other.Start(service.Port, 1);
        await other.Wait("WELCOME");

        var cutAt = ModWorker.Clock.Elapsed;
        proxy.MuteServer = true;
        proxy.MuteWorker = bothWays;

        var stopped = await mute.Wait("DIG_STOP");
        Assert.True(stopped.At - cutAt < TimeSpan.FromSeconds(7.5), $"siguió {(stopped.At - cutAt).TotalSeconds:F1} s");
        var taken = await other.Wait("DIG_START");
        Assert.True(stopped.At < taken.At, "otro excavaba su sector mientras él seguía");

        var view = await service.Completed(id);
        Assert.Equal("verified", view.Layers[0].Sectors[0].Status);
        Assert.Empty(other.Lines("CONFLICT"));
        Assert.Single(mute.Lines("DIG_START"));
    }
}

public class ModRestartTests(PostgresCluster cluster)
{
    [Fact]
    public async Task OrchestratorRestart_LosesNoWork()
    {
        await using var service = await LiveService.Create(cluster);
        var quick = await service.Register("mod1");
        var slow = await service.Register("mod2");
        var id = await service.StartProject(2, 1);
        quick.Start(service.Port, 2);
        slow.Start(service.Port, 6);
        await quick.Wait("DIG_START");
        await slow.Wait("DIG_START");

        var port = service.Port;
        await service.Stop();
        await quick.Wait("COMPLETED"); // termina sin nadie a quien entregarlo
        await service.Start(port);

        LiveService.AssertCleanRun(await service.Completed(id), quick, slow);
        Assert.Empty(slow.Lines("DIG_STOP"));
    }

    [Fact]
    public async Task KilledWithUnconfirmedCompletion_DeliversItAfterRestarting()
    {
        await using var service = await LiveService.Create(cluster);
        var worker = await service.Register("mod1");
        var id = await service.StartProject(1, 1);
        await using var proxy = new Proxy(service.Port);
        worker.Start(proxy.Port, 2);
        await worker.Wait("DIG_START");

        proxy.Cut();
        await worker.Wait("COMPLETED");
        worker.Kill();
        Assert.Contains("TaskCompleted", await File.ReadAllTextAsync(worker.StateFile));
        Assert.Equal("mining", (await service.Project(id)).Layers[0].Sectors[0].Status);
        proxy.Restore();
        worker.Start(proxy.Port, 2);

        // Las líneas del primer proceso siguen ahí: solo hubo una excavación, y luego el repaso.
        LiveService.AssertCleanRun(await service.Completed(id), worker);
        Assert.Equal(["mine", "verify"], worker.Lines("DIG_START").Select(l => l.Line.Split(' ')[2]));
    }
}
