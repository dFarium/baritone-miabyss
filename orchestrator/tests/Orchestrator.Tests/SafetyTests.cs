namespace Orchestrator.Tests;

/// <summary>Muerte, reactivación y avisos (docs/16-seguridad.md).</summary>
public class SafetyTests(PostgresCluster cluster)
{
    private static Task<long> Events(Rig rig, string kind) => rig.Count($"SELECT count(*) FROM events WHERE kind = '{kind}'");

    [Fact]
    public async Task DeadWorker_GetsNoWorkUntilReactivated_AndAnotherClosesTheLayer()
    {
        await using var rig = await Rig.Create(cluster, 2, Rig.Grid(2, 1));
        await rig.Dispatch();
        var (dead, alive) = (rig.Workers[0], rig.Workers[1]);
        var held = rig.Held[dead];
        var death = rig.Message("WorkerStopped", new WorkerStoppedBody("dead"), held);
        Assert.Equal(Reply.Ok, (await rig.Send(dead, death)).Reply);
        rig.Held.Remove(dead);
        // El mismo mensaje otra vez y otra muerte sin asignación no duplican la alerta.
        Assert.Equal(Reply.Ok, (await rig.Send(dead, death)).Reply);
        Assert.Equal(Reply.Ok, await rig.Send(dead, "WorkerStopped", new WorkerStoppedBody("dead")));
        Assert.Equal(1, await Events(rig, "worker_dead"));
        // Informar de que ya no está muerto no basta.
        Assert.Equal(Reply.Ok, await rig.Send(dead, "WorkerStateChanged", new WorkerStateChangedBody("WAITING_FOR_ASSIGNMENT")));

        await rig.Complete(alive);
        var next = Assert.Single(await rig.Dispatch());
        Assert.Equal((alive, held.Task.Sector), (next.WorkerId, ((TaskAssignedBody)next.Body).Sector));
        await rig.Complete(alive);
        for (var i = 0; i < 2; i++)
        {
            Assert.Equal(alive, Assert.Single(await rig.Dispatch()).WorkerId);
            await rig.Complete(alive);
        }
        Assert.Equal("completed", (await rig.View()).Status);
    }

    [Fact]
    public async Task Reactivate_SendsACommandThatAProjectPauseDoesNotSupersede()
    {
        await using var rig = await Rig.Create(cluster, 2, Rig.Grid(4, 1));
        var worker = rig.Workers[0];
        await rig.Send(worker, "WorkerStopped", new WorkerStoppedBody("dead"));
        await rig.Dispatch();
        Assert.DoesNotContain(worker, rig.Held.Keys);

        var notice = Assert.Single(await rig.Engine.Reactivate(worker));
        Assert.Equal("reactivate", ((CommandIssuedBody)notice.Body).Command);
        Assert.Equal(409, (await Assert.ThrowsAsync<ApiException>(() => rig.Engine.Reactivate(worker))).Status);
        Assert.Equal(404, (await Assert.ThrowsAsync<ApiException>(() => rig.Engine.Reactivate(999))).Status);

        await rig.Engine.ChangeStatus(rig.Project, "pause");
        var pending = (await rig.Register(worker)).PendingCommands.Select(n => ((CommandIssuedBody)n.Body).Command);
        Assert.Equal(["reactivate", "pause"], pending);

        await rig.Engine.ChangeStatus(rig.Project, "resume");
        await rig.Dispatch();
        Assert.Contains(worker, rig.Held.Keys);
    }

    [Fact]
    public async Task ProjectPauseAndResume_AlsoSendTheConfiguration()
    {
        await using var rig = await Rig.Create(cluster, 1);
        foreach (var (action, status) in new[] { ("pause", "paused"), ("resume", "running") })
        {
            var notices = await rig.Engine.ChangeStatus(rig.Project, action);
            Assert.Equal(["CommandIssued", "ConfigurationChanged"], notices.Select(n => n.Type));
            Assert.Equal(status, ((ProjectConfig)notices[1].Body).ProjectStatus);
        }
    }

    [Fact]
    public async Task Alerts_AreRecordedOncePerMessage()
    {
        await using var rig = await Rig.Create(cluster, 1);
        var worker = rig.Workers[0];
        var persists = rig.Message("WorkerStateChanged", new WorkerStateChangedBody("WAITING_FOR_SAFETY", "threat_persists"));
        await rig.Send(worker, persists);
        await rig.Send(worker, persists);
        Assert.Equal(1, await Events(rig, "threat_persists"));

        await rig.Send(worker, "WorkerStopped", new WorkerStoppedBody("dead"));
        for (var i = 0; i < 2; i++)
            await rig.Send(worker, "WorkerStateChanged", new WorkerStateChangedBody("DEAD", "dead_stranded"));
        Assert.Equal(1, await Events(rig, "dead_stranded"));
        Assert.Equal(Reply.Rejected("invalid_message"),
            await rig.Send(worker, "WorkerStateChanged", new WorkerStateChangedBody("DEAD", "otra")));

        var dashboard = await rig.Engine.Dashboard(new HashSet<long> { worker });
        Assert.True(Assert.Single(dashboard.Workers).Dead);
        Assert.Equal(["dead_stranded", "worker_dead", "threat_persists"], dashboard.Alerts.Select(a => a.Kind));
    }

    [Fact]
    public async Task Alerts_AKnownCauseReplacesTheGenericWaiting()
    {
        await using var rig = await Rig.Create(cluster, 1);
        var worker = rig.Workers[0];
        Task<Reply> Report(string state, string? alert = null) =>
            rig.Send(worker, "WorkerStateChanged", new WorkerStateChangedBody(state, alert));

        Assert.Equal(Reply.Ok, await Report("MINING", "no_potions"));
        Assert.Equal(Reply.Ok, await Report("MINING", "no_food"));
        foreach (var cause in new[] { "no_pick", "storage_full" })
        {
            Assert.Equal(Reply.Ok, await Report("MINING"));
            Assert.Equal(Reply.Ok, await Report("WAITING_FOR_OPERATOR", cause));
        }
        Assert.Equal(0, await Events(rig, "WAITING_FOR_OPERATOR"));
        string[] causes = ["no_potions", "no_food", "no_pick", "storage_full"];
        Assert.Equal(causes, (await rig.Engine.GetProject(rig.Project)).Alerts.Select(a => a.Kind));
        Assert.Equal(causes.Reverse(), (await rig.Engine.Dashboard(new HashSet<long>())).Alerts.Select(a => a.Kind));

        // Las pociones no explican una espera: pasada la causa anterior, el aviso genérico sigue.
        rig.Clock.Advance(61);
        await Report("MINING");
        await Report("WAITING_FOR_OPERATOR", "no_potions");
        Assert.Equal(1, await Events(rig, "WAITING_FOR_OPERATOR"));
    }

    [Fact]
    public async Task Alerts_ACauseGivenShortlyBeforeAlsoExplainsTheWaiting()
    {
        await using var rig = await Rig.Create(cluster, 2);
        var (worker, other) = (rig.Workers[0], rig.Workers[1]);
        Task<Reply> Report(long who, string state, string? alert = null) =>
            rig.Send(who, "WorkerStateChanged", new WorkerStateChangedBody(state, alert));

        await Report(worker, "DEPOSITING", "no_pick");
        rig.Clock.Advance(20);
        await Report(worker, "WAITING_FOR_OPERATOR");
        Assert.Equal(0, await Events(rig, "WAITING_FOR_OPERATOR"));
        // La causa es de cada worker, y caduca.
        await Report(other, "WAITING_FOR_OPERATOR");
        Assert.Equal(1, await Events(rig, "WAITING_FOR_OPERATOR"));
        await Report(worker, "DEPOSITING");
        rig.Clock.Advance(41);
        await Report(worker, "WAITING_FOR_OPERATOR");
        Assert.Equal(2, await Events(rig, "WAITING_FOR_OPERATOR"));

        rig.Clock.Advance(61);
        await Report(worker, "DEPOSITING");
        await Report(worker, "WAITING_FOR_OPERATOR", "wrong_server");
        Assert.Equal((2L, 1L), (await Events(rig, "WAITING_FOR_OPERATOR"), await Events(rig, "wrong_server")));
    }

    [Fact]
    public void SafeRoom_HasUpToEightSpots()
    {
        StorageLocation[] Spots(int count) =>
            Enumerable.Range(0, count).Select(i => new StorageLocation("safe", new Position(i, 0, 40), new Position(i, 0, 40))).ToArray();
        Assert.Empty(Planner.Validate(Rig.SmallArea() with { Storage = Spots(8) }));
        Assert.Single(Planner.Validate(Rig.SmallArea() with { Storage = Spots(9) }));
    }
}
