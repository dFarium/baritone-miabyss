namespace Orchestrator.Tests;

/// <summary>Los casos de la tabla de docs/10-orquestador.md, sin transporte.</summary>
public class RuleTests(PostgresCluster cluster)
{
    [Fact]
    public async Task EightWorkers_ClearEveryLayerInOrder()
    {
        await using var rig = await Rig.Create(cluster, 8);
        var assigned = new List<(string Kind, int Layer, int Ix, int Iz)>();
        for (var round = 0; round < 100; round++)
        {
            var notices = await rig.Dispatch();
            var view = await rig.View();
            var open = view.Layers.FirstOrDefault(l => l.Status != "verified");
            foreach (var n in notices)
            {
                var task = (TaskAssignedBody)n.Body;
                Assert.Equal(open!.Number, task.Layer);
                assigned.Add((task.Kind, task.Layer, task.Sector.Ix, task.Sector.Iz));
            }
            Assert.Equal(rig.Held.Count, rig.Held.Values.Select(h => h.Place).Distinct().Count());
            if (rig.Held.Count == 0) break;
            await rig.CompleteAll();
        }

        var final = await rig.View();
        Assert.Equal("completed", final.Status);
        Assert.Equal([5, 5, 2], final.Layers.Select(l => l.MaxY - l.MinY + 1));
        Assert.All(final.Layers, l => Assert.Equal((8, 8, "verified"), (l.TotalSectors, l.VerifiedSectors, l.Status)));
        // Cada sector se excavó una vez y se repasó una vez.
        Assert.Equal(48, assigned.Count);
        Assert.Equal(48, assigned.Distinct().Count());
    }

    [Fact]
    public async Task Verification_WaitsForTheWholeLayerToBeMined()
    {
        await using var rig = await Rig.Create(cluster, 8);
        await rig.Dispatch();
        foreach (var worker in rig.Workers.Take(7)) await rig.Complete(worker);
        Assert.Empty(await rig.Dispatch());

        await rig.Complete(rig.Workers[7]);
        var notices = await rig.Dispatch();
        Assert.Equal(8, notices.Count);
        Assert.All(notices, n => Assert.Equal("verify", ((TaskAssignedBody)n.Body).Kind));
    }

    [Fact]
    public async Task SlowWorker_TheOthersShareTheRest()
    {
        await using var rig = await Rig.Create(cluster, 3);
        await rig.Dispatch();
        var slow = rig.Workers[0];
        var done = rig.Workers.ToDictionary(w => w, _ => 0);
        for (var round = 0; round < 10 && (await rig.View()).Layers[0].Status == "mining"; round++)
        {
            foreach (var worker in rig.Workers.Skip(1).Where(rig.Held.ContainsKey).ToList())
            {
                await rig.Complete(worker);
                done[worker]++;
            }
            await rig.Dispatch();
            if ((await rig.View()).Layers[0].Sectors.Count(s => s.Status == "mined") == 7) break;
            Assert.Equal(Reply.Ok, await rig.Heartbeat(slow));
        }
        Assert.Equal(7, done.Values.Sum());
        Assert.All(rig.Workers.Skip(1), w => Assert.True(done[w] >= 3));
        Assert.Equal(1, (await rig.Sector(rig.Held[slow].Place)).Generation);
    }

    [Fact]
    public async Task Disconnected_AnotherTakesTheSectorAfterTheDeadlineNotBefore()
    {
        await using var rig = await Rig.Create(cluster, 3, Rig.SmallArea(activeWorkers: 2));
        await rig.Dispatch();
        var (gone, busy, idle) = (rig.Workers[0], rig.Workers[1], rig.Workers[2]);
        var lost = rig.Held[gone];
        Assert.False(rig.Held.ContainsKey(idle));

        foreach (var step in new[] { 2.0, 2, 2, 2, 2, 2, 2, 0.9 }) // 14,9 s: plazo de 10 más margen de 5
        {
            rig.Clock.Advance(step);
            await rig.Heartbeat(busy);
            await rig.Engine.Sweep();
            Assert.Empty(await rig.Dispatch(gone));
        }
        Assert.Equal(gone, (await rig.Sector(lost.Place)).WorkerId);

        rig.Clock.Advance(0.1);
        await rig.Engine.Sweep();
        var notice = Assert.Single(await rig.Dispatch(gone));
        Assert.Equal(idle, notice.WorkerId);
        Assert.Equal(lost.Place, rig.Held[idle].Place);
        Assert.Equal(lost.Generation + 1, rig.Held[idle].Generation);
        Assert.Equal(1, await rig.Count("SELECT count(*) FROM events WHERE kind = 'lease_expired'"));
    }

    [Fact]
    public async Task WorkerStopped_FreesTheSectorWithoutWaiting()
    {
        await using var rig = await Rig.Create(cluster, 2, Rig.SmallArea(activeWorkers: 1));
        await rig.Dispatch();
        var (first, second) = (rig.Workers[0], rig.Workers[1]);
        var held = rig.Held[first];

        Assert.Equal(Reply.Ok, await rig.Send(first, "WorkerStopped", new WorkerStoppedBody("operator"), held));
        Assert.Equal("pending", (await rig.Sector(held.Place)).Status);
        await rig.Dispatch(first);
        Assert.Equal(held.Place, rig.Held[second].Place);
    }

    [Fact]
    public async Task LateReturn_OldGenerationChangesNothing()
    {
        await using var rig = await Rig.Create(cluster, 2, Rig.SmallArea(activeWorkers: 1));
        await rig.Dispatch();
        var (gone, other) = (rig.Workers[0], rig.Workers[1]);
        var old = rig.Held[gone];

        // Vencido pero aún sin liberar: ya no se renueva ni admite avances.
        rig.Clock.Advance(11);
        Assert.Equal(Reply.Rejected("lease_expired"), await rig.Heartbeat(gone));
        Assert.Equal(Reply.Rejected("lease_expired"), await rig.Send(gone, "TaskProgress", new TaskProgressBody(5), old));
        Assert.Null((await rig.Register(gone)).Welcome.Assignment);

        rig.Clock.Advance(4);
        await rig.Engine.Sweep();
        await rig.Dispatch(gone);
        Assert.Equal(old.Place, rig.Held[other].Place);
        var before = await rig.Sector(old.Place);

        var stale = Reply.Rejected("stale_assignment");
        Assert.Equal(stale, await rig.Heartbeat(gone, old));
        Assert.Equal(stale, await rig.Send(gone, "TaskAcknowledged", new TaskAcknowledgedBody(), old));
        Assert.Equal(stale, await rig.Send(gone, "TaskProgress", new TaskProgressBody(999), old));
        Assert.Equal(stale, await rig.Send(gone, "TaskCompleted", new TaskCompletedBody(999), old));
        Assert.Equal(stale, await rig.Send(gone, "WorkerStopped", new WorkerStoppedBody("late"), old));
        Assert.Equal(before, await rig.Sector(old.Place));

        // Ni con los datos de la asignación nueva puede otro worker tocarla.
        Assert.Equal(stale, await rig.Send(gone, "TaskCompleted", new TaskCompletedBody(999), rig.Held[other]));
        var wrongGeneration = rig.Held[other] with { Generation = old.Generation };
        Assert.Equal(stale, await rig.Send(other, "TaskCompleted", new TaskCompletedBody(999), wrongGeneration));
        Assert.Equal(Reply.Ok, await rig.Complete(other));
    }

    [Fact]
    public async Task Reconnect_WithinTheDeadlineKeepsTheSameAssignment()
    {
        await using var rig = await Rig.Create(cluster, 1);
        await rig.Dispatch();
        var worker = rig.Workers[0];
        rig.Clock.Advance(8);

        var welcome = (await rig.Register(worker)).Welcome;
        Assert.Equal(rig.Held[worker].Assignment, welcome.Assignment!.AssignmentId);
        Assert.Equal(rig.Held[worker].Generation, welcome.Assignment.Generation);
        Assert.Equal(rig.Held[worker].Task, welcome.Assignment.Task);
        rig.Clock.Advance(9);
        Assert.Equal(Reply.Ok, await rig.Heartbeat(worker));
    }

    [Fact]
    public async Task RepeatedAndDisorderedMessages_ApplyOnce()
    {
        await using var rig = await Rig.Create(cluster, 2);
        await rig.Dispatch();
        var worker = rig.Workers[0];
        var held = rig.Held[worker];

        var deposit = rig.Message("DepositMade", new DepositMadeBody(rig.Project, [new ItemCount("minecraft:stone", 64)]));
        var replies = await Task.WhenAll(Enumerable.Range(0, 10).Select(_ => rig.Send(worker, deposit)));
        Assert.All(replies, r => Assert.Equal(Reply.Ok, r.Reply));
        Assert.Equal(64, (await rig.View()).Config.StoneDeposited);

        var newer = rig.Message("TaskProgress", new TaskProgressBody(500), held, atSeq: 20);
        var older = rig.Message("TaskProgress", new TaskProgressBody(200), held, atSeq: 19);
        await rig.Send(worker, newer);
        rig.Clock.Advance(5);
        Assert.Equal(Reply.Ok, (await rig.Send(worker, older)).Reply);
        Assert.Equal(500, (await rig.Sector(held.Place)).BlocksCleared);

        await rig.Send(worker, rig.Message("WorkerStateChanged", new WorkerStateChangedBody("MINING"), atSeq: 31));
        await rig.Send(worker, rig.Message("WorkerStateChanged", new WorkerStateChangedBody("NAVIGATING"), atSeq: 30));
        Assert.Equal("MINING", (await rig.Engine.ListWorkers(new HashSet<long>()))[0].State);

        var completed = rig.Message("TaskCompleted", new TaskCompletedBody(1280), held);
        Assert.Equal(Reply.Ok, (await rig.Send(worker, completed)).Reply);
        Assert.Equal(Reply.Ok, (await rig.Send(worker, completed)).Reply);
        Assert.Equal("mined", (await rig.Sector(held.Place)).Status);

        // El acuse que llega después de terminar se rechaza, y la repetición recibe la misma respuesta.
        var lateAck = rig.Message("TaskAcknowledged", new TaskAcknowledgedBody(), held);
        Assert.Equal(Reply.Rejected("stale_assignment"), (await rig.Send(worker, lateAck)).Reply);
        Assert.Equal(Reply.Rejected("stale_assignment"), (await rig.Send(worker, lateAck)).Reply);
    }

    [Fact]
    public async Task CompactedBlocks_AreRecordedWithoutCountingAsStone()
    {
        await using var rig = await Rig.Create(cluster, 1);
        await rig.Dispatch();
        Assert.Equal(Reply.Ok, (await rig.Send(rig.Workers[0], rig.Message("DepositMade",
            new DepositMadeBody(rig.Project, [new ItemCount("minecraft:coal_block", 7)])))).Reply);
        Assert.Equal(7, await rig.Count("SELECT sum(count) FROM deposits WHERE item = 'minecraft:coal_block' AND NOT is_stone"));
        Assert.Equal(0, (await rig.View()).Config.StoneDeposited);
    }

    [Fact]
    public async Task InvalidMessages_AreRejected()
    {
        await using var rig = await Rig.Create(cluster, 1);
        await rig.Dispatch();
        var worker = rig.Workers[0];
        var invalid = Reply.Rejected("invalid_message");

        Assert.Equal(Reply.Rejected("unknown_type"), await rig.Send(worker, "Dance", new HeartbeatBody()));
        Assert.Equal(invalid, await rig.Send(worker, "TaskProgress", new HeartbeatBody(), rig.Held[worker]));
        Assert.Equal(invalid, await rig.Send(worker, "TaskProgress", new TaskProgressBody(-1), rig.Held[worker]));
        Assert.Equal(invalid, await rig.Send(worker, "WorkerStateChanged", new WorkerStateChangedBody("FLYING")));
        Assert.Equal(invalid, await rig.Send(worker, "DepositMade",
            new DepositMadeBody(rig.Project, [new ItemCount("minecraft:stone", -5)])));
        Assert.Equal(Reply.Rejected("unknown_project"),
            await rig.Send(worker, "DepositMade", new DepositMadeBody(999, [new ItemCount("minecraft:stone", 1)])));
        Assert.Equal(Reply.Rejected("unknown_command"),
            await rig.Send(worker, "CommandAcknowledged", new CommandAcknowledgedBody(999)));
        Assert.Equal(Reply.Rejected("stale_assignment"),
            await rig.Send(worker, "TaskCompleted", new TaskCompletedBody(1)));
    }

    [Fact]
    public async Task Progress_IsStoredAtMostEveryFiveSeconds()
    {
        await using var rig = await Rig.Create(cluster, 1);
        await rig.Dispatch();
        var worker = rig.Workers[0];
        var held = rig.Held[worker];
        for (var second = 0; second < 8; second++)
        {
            Assert.Equal(Reply.Ok, await rig.Send(worker, "TaskProgress", new TaskProgressBody(second * 10 + 10), held));
            rig.Clock.Advance(1);
        }
        Assert.Equal(2, await rig.Count("SELECT count(*) FROM metric_samples"));
        Assert.Equal(60, (await rig.Sector(held.Place)).BlocksCleared);
    }

    [Fact]
    public async Task RestartedOrchestrator_ContinuesWhereItWas()
    {
        await using var rig = await Rig.Create(cluster, 8);
        await rig.Dispatch();
        foreach (var worker in rig.Workers.Take(3)) await rig.Complete(worker);
        var before = (await rig.View()).Layers.SelectMany(l => l.Sectors).ToList();

        rig.Restart();
        Assert.Equal(before, (await rig.View()).Layers.SelectMany(l => l.Sectors).ToList());
        foreach (var worker in rig.Held.Keys) Assert.Equal(Reply.Ok, await rig.Heartbeat(worker));
        await rig.Finish();

        Assert.Equal("completed", (await rig.View()).Status);
        Assert.All((await rig.View()).Layers.SelectMany(l => l.Sectors), s => Assert.Equal(2, s.Generation));
    }

    [Fact]
    public async Task FromEightToThreeWorkers_FiveFinishAndWait()
    {
        await using var rig = await Rig.Create(cluster, 8, Rig.SmallArea(width: 128));
        await rig.Dispatch();
        Assert.Equal(8, rig.Held.Count);
        await rig.Engine.UpdateConfig(rig.Project, new UpdateConfigRequest(ActiveWorkers: 3));

        foreach (var worker in rig.Workers.Take(5))
        {
            Assert.Equal(Reply.Ok, await rig.Complete(worker));
            Assert.Empty(await rig.Dispatch());
        }
        await rig.Complete(rig.Workers[5]);
        Assert.Single(await rig.Dispatch());
        Assert.Equal(3, rig.Held.Count);
    }

    [Fact]
    public async Task Verification_FindingBlocksRedoesTheSectorBeforeClosingTheLayer()
    {
        await using var rig = await Rig.Create(cluster, 8);
        await rig.Dispatch();
        await rig.CompleteAll();
        await rig.Dispatch();
        var finder = rig.Workers[0];
        var place = rig.Held[finder].Place;

        for (var attempt = 1; attempt <= 3; attempt++)
        {
            Assert.Equal(Reply.Ok, await rig.Complete(finder, clean: false));
            await rig.CompleteAll();
            var view = await rig.View();
            Assert.Equal(("verifying", "locked"), (view.Layers[0].Status, view.Layers[1].Status));
            Assert.Equal(attempt, (await rig.Sector(place)).ReworkCount);
            Assert.Equal(attempt >= 3 ? 1 : 0, view.Alerts.Count(a => a.Kind == "repeated_rework"));

            await rig.Dispatch();
            var (miner, mine) = Assert.Single(rig.Held);
            Assert.Equal(("mine", place), (mine.Task.Kind, mine.Place));
            await rig.Complete(miner);
            // El rehecho y sus tres vecinos.
            Assert.Equal(4, (await rig.Dispatch()).Count);
            finder = rig.Held.Single(h => h.Value.Place == place).Key;
        }
        await rig.CompleteAll();
        Assert.Equal(("verified", "mining"), ((await rig.View()).Layers[0].Status, (await rig.View()).Layers[1].Status));
    }

    [Fact]
    public async Task RedoneSector_SendsItsNeighboursToBeVerifiedAgain()
    {
        await using var rig = await Rig.Create(cluster, 8);
        await rig.Dispatch();
        await rig.CompleteAll();
        await rig.Dispatch();
        var holders = rig.Held.ToDictionary(h => (h.Value.Place.Ix, h.Value.Place.Iz), h => h.Key);
        var (redone, busy) = (holders[(0, 0)], holders[(1, 0)]);

        Assert.Equal(Reply.Ok, await rig.Complete(redone, clean: false));
        foreach (var worker in rig.Held.Keys.Where(w => w != busy).ToList()) await rig.Complete(worker);
        var notice = Assert.Single(await rig.Dispatch());
        Assert.Equal(("mine", (0, 0, 0)), (rig.Held[notice.WorkerId].Task.Kind, rig.Held[notice.WorkerId].Place));
        await rig.Complete(notice.WorkerId);

        async Task<string> Status(int ix, int iz) => (await rig.Sector((0, ix, iz))).Status;
        Assert.Equal("mined", await Status(0, 1));
        Assert.Equal("mined", await Status(1, 1));
        Assert.Equal("verifying", await Status(1, 0)); // conserva su asignación
        foreach (var (ix, iz) in new[] { (2, 0), (2, 1), (3, 0), (3, 1) })
            Assert.Equal("verified", await Status(ix, iz));

        Assert.Equal(Reply.Ok, await rig.Complete(busy, clean: true));
        Assert.Equal("mined", await Status(1, 0));
        Assert.Equal("verifying", (await rig.View()).Layers[0].Status);

        await rig.Finish();
        var view = await rig.View();
        Assert.Equal("completed", view.Status);
        Assert.Equal([4, 3, 2, 2, 3, 3, 2, 2], view.Layers[0].Sectors.Select(s => s.Generation));
    }

    [Fact]
    public async Task ExpiredVerification_DoesNotCountIfANeighbourWasRedoneMeanwhile()
    {
        await using var rig = await Rig.Create(cluster, 8);
        await rig.Dispatch();
        await rig.CompleteAll();
        await rig.Dispatch();
        var holders = rig.Held.ToDictionary(h => (h.Value.Place.Ix, h.Value.Place.Iz), h => h.Key);
        var (redone, lost) = (holders[(0, 0)], holders[(1, 0)]);
        await rig.Complete(redone, clean: false);
        foreach (var worker in rig.Held.Keys.Where(w => w != lost).ToList()) await rig.Complete(worker);

        rig.Clock.Advance(16);
        await rig.Engine.Sweep();
        var notice = Assert.Single(await rig.Engine.Dispatch([redone]));
        var mine = new Held(notice.Assignment!.Value, notice.Generation!.Value, (TaskAssignedBody)notice.Body);
        Assert.Equal((0, 0, 0), mine.Place);
        Assert.Equal(Reply.Ok, await rig.Send(redone, "TaskCompleted", new TaskCompletedBody(1), mine));

        Assert.Equal(Reply.Ok, await rig.Complete(lost, clean: true));
        Assert.Equal("mined", (await rig.Sector((0, 1, 0))).Status);
    }

    [Fact]
    public async Task LateCompletion_CountsWhileNobodyElseTookTheSector()
    {
        await using var rig = await Rig.Create(cluster, 8);
        await rig.Dispatch();
        foreach (var kind in new[] { "mine", "verify" })
        {
            Assert.All(rig.Held.Values, h => Assert.Equal(kind, h.Task.Kind));
            rig.Clock.Advance(60);
            await rig.Engine.Sweep();
            Assert.Equal(0, await rig.Count("SELECT count(*) FROM assignments WHERE ended_at IS NULL"));
            await rig.CompleteAll();
            Assert.All((await rig.View()).Layers[0].Sectors,
                s => Assert.Equal(kind == "mine" ? "mined" : "verified", s.Status));
            await rig.Dispatch();
        }
        Assert.Equal("mining", (await rig.View()).Layers[1].Status);

        // Quien avisó de que paró ya no puede darla por hecha.
        var (worker, held) = rig.Held.First();
        await rig.Send(worker, "WorkerStopped", new WorkerStoppedBody("x"), held);
        Assert.Equal(Reply.Rejected("stale_assignment"), await rig.Complete(worker));
    }

    /// <summary>Solo las órdenes: la pausa y la reanudación mandan además la configuración.</summary>
    private static async Task<List<Notice>> Commands(Rig rig, string action) =>
        (await rig.Engine.ChangeStatus(rig.Project, action)).Where(n => n.Type == "CommandIssued").ToList();

    [Fact]
    public async Task Commands_AreRepeatedUntilAcknowledgedOrSuperseded()
    {
        await using var rig = await Rig.Create(cluster, 2);
        var pause = await Commands(rig, "pause");
        rig.Clock.Advance(4.9);
        Assert.Empty(await rig.Engine.CommandsToResend(rig.Workers));
        rig.Clock.Advance(0.1);
        var again = await rig.Engine.CommandsToResend([rig.Workers[0]]);
        Assert.Equal(pause[0].Id, Assert.Single(again).Id);
        Assert.Empty(await rig.Engine.CommandsToResend([rig.Workers[0]]));

        var command = (CommandIssuedBody)again[0].Body;
        await rig.Send(rig.Workers[0], "CommandAcknowledged", new CommandAcknowledgedBody(command.CommandId));
        rig.Clock.Advance(5);
        Assert.Equal(pause[1].Id, Assert.Single(await rig.Engine.CommandsToResend(rig.Workers)).Id);

        var resume = await Commands(rig, "resume");
        rig.Clock.Advance(5);
        Assert.Equal(resume.Select(n => n.Id), (await rig.Engine.CommandsToResend(rig.Workers)).Select(n => n.Id).Order());
    }

    [Fact]
    public async Task Quota_CountsEachStoneAndWarnsWhenBothAreFull()
    {
        await using var rig = await Rig.Create(cluster, 3, Rig.SmallArea(quota: 100));
        var worker = rig.Workers[0];
        Task<Handled> Deposit(params ItemCount[] items) =>
            rig.Send(worker, rig.Message("DepositMade", new DepositMadeBody(rig.Project, items)));

        var first = await Deposit(new("minecraft:stone", 60), new("minecraft:raw_iron", 500), new("minecraft:gravel", 500),
            new("minecraft:coal_ore", 500), new("minecraft:sandstone", 500));
        Assert.Empty(first.Notices);
        Assert.Equal((60L, false, 0L, false, false), Quota(await rig.View()));

        // Se llena solo la de stone: los workers se enteran, pero aún no hay aviso de cuota.
        var stone = await Deposit(new ItemCount("minecraft:stone", 40));
        Assert.Equal(rig.Workers, stone.Notices.Select(n => n.WorkerId));
        Assert.All(stone.Notices, n => Assert.True(((ProjectConfig)n.Body).StoneReached));
        Assert.Equal((100L, true, 0L, false, false), Quota(await rig.View()));
        Assert.Equal(0, await rig.Count("SELECT count(*) FROM events WHERE kind = 'quota_reached'"));

        var full = await Deposit(new ItemCount("minecraft:cobblestone", 130));
        Assert.Equal(rig.Workers, full.Notices.Select(n => n.WorkerId));
        Assert.All(full.Notices, n => Assert.True(((ProjectConfig)n.Body).QuotaReached));
        Assert.NotEqual(stone.Notices[0].Id, full.Notices[0].Id);
        Assert.Equal((100L, true, 130L, true, true), Quota(await rig.View()));
        Assert.Empty((await Deposit(new ItemCount("minecraft:stone", 1))).Notices);
        Assert.Equal(1, await rig.Count("SELECT count(*) FROM events WHERE kind = 'quota_reached'"));

        var (config, notices) = await rig.Engine.UpdateConfig(rig.Project, new UpdateConfigRequest(CobbleQuota: 200));
        Assert.False(config.QuotaReached);
        Assert.True(config.StoneReached);
        Assert.Equal((100, 200, 2), (config.StoneQuota, config.CobbleQuota, config.Revision));
        Assert.Equal(3, notices.Count);
        Assert.Equal(3, (await Deposit(new ItemCount("minecraft:cobblestone", 100))).Notices.Count);
        Assert.Equal(2, await rig.Count("SELECT count(*) FROM configuration_revisions"));

        static (long, bool, long, bool, bool) Quota(ProjectView view) => (view.Config.StoneDeposited, view.Config.StoneReached,
            view.Config.CobbleDeposited, view.Config.CobbleReached, view.Config.QuotaReached);
    }

    [Fact]
    public async Task PauseResumeStop_SendCommandsUntilAcknowledged()
    {
        await using var rig = await Rig.Create(cluster, 2, Rig.SmallArea(activeWorkers: 1));
        await rig.Dispatch();
        var worker = rig.Workers[0];

        var pause = await Commands(rig, "pause");
        Assert.Equal(rig.Workers, pause.Select(n => n.WorkerId));
        Assert.Equal(Reply.Ok, await rig.Heartbeat(worker));
        await rig.Complete(worker);
        Assert.Empty(await rig.Dispatch());

        var pending = Assert.Single((await rig.Register(worker)).PendingCommands);
        Assert.Equal(pause[0].Id, pending.Id);
        var command = (CommandIssuedBody)pending.Body;
        Assert.Equal(Reply.Ok, await rig.Send(worker, "CommandAcknowledged", new CommandAcknowledgedBody(command.CommandId)));
        Assert.Empty((await rig.Register(worker)).PendingCommands);

        await rig.Engine.ChangeStatus(rig.Project, "resume");
        await rig.Dispatch();
        Assert.Single(rig.Held);

        await rig.Engine.ChangeStatus(rig.Project, "stop");
        var (holder, held) = Assert.Single(rig.Held);
        // La orden de reanudar queda sin efecto: solo se reenvía la de detener.
        var stop = Assert.Single((await rig.Register(holder)).PendingCommands);
        Assert.Equal("stop", ((CommandIssuedBody)stop.Body).Command);
        Assert.Equal(Reply.Rejected("project_stopped"), await rig.Heartbeat(holder));
        Assert.Equal(Reply.Ok, await rig.Send(holder, "WorkerStopped", new WorkerStoppedBody("stop"), held));
        Assert.Empty(await rig.Dispatch());
        Assert.Equal(0, await rig.Count("SELECT count(*) FROM assignments WHERE ended_at IS NULL"));
    }

    [Fact]
    public async Task OnlyOneActiveProject_AndTransitionsAreChecked()
    {
        await using var rig = await Rig.Create(cluster, 1);
        var other = await rig.Engine.CreateProject(Rig.SmallArea());
        Assert.Equal(409, (await Fails(other, "start")).Status);
        Assert.Equal(409, (await Fails(rig.Project, "resume")).Status);
        Assert.Equal(404, (await Fails(999, "start")).Status);
        // Detener un proyecto que nunca arrancó no manda órdenes a nadie.
        Assert.Empty(await rig.Engine.ChangeStatus(other, "stop"));
        Assert.Equal(409, (await Fails(other, "start")).Status);

        Task<ApiException> Fails(long id, string action) =>
            Assert.ThrowsAsync<ApiException>(() => rig.Engine.ChangeStatus(id, action));
    }

    [Fact]
    public async Task ConcurrentMessages_NeverLoseOrDoubleASector()
    {
        await using var rig = await Rig.Create(cluster, 8, Rig.SmallArea(width: 128));
        for (var round = 0; round < 40; round++)
        {
            // Varios repartos a la vez y todas las entregas a la vez.
            var notices = (await Task.WhenAll(Enumerable.Range(0, 4).Select(_ => rig.Engine.Dispatch(rig.Workers))))
                .SelectMany(n => n).ToList();
            Assert.Equal(notices.Count, notices.Select(n => n.WorkerId).Distinct().Count());
            if (notices.Count == 0) break;
            var replies = await Task.WhenAll(notices.Select(n => rig.Send(n.WorkerId, "TaskCompleted",
                new TaskCompletedBody(1, ((TaskAssignedBody)n.Body).Kind == "verify" ? true : null),
                new Held(n.Assignment!.Value, n.Generation!.Value, (TaskAssignedBody)n.Body))));
            Assert.All(replies, r => Assert.Equal(Reply.Ok, r));
        }
        var view = await rig.View();
        Assert.Equal("completed", view.Status);
        Assert.All(view.Layers.SelectMany(l => l.Sectors), s => Assert.Equal(("verified", 2), (s.Status, s.Generation)));
    }

    [Fact]
    public async Task DepositsWhileAssigning_DoNotDeadlock()
    {
        // Un worker libre que deposita mientras se le reparte: los dos caminos tocan su fila y la del proyecto.
        await using var rig = await Rig.Create(cluster, 8);
        for (var round = 0; round < 30; round++)
        {
            var deposits = rig.Workers.Select(w => rig.Send(w, "DepositMade",
                new DepositMadeBody(rig.Project, [new ItemCount("minecraft:stone", 1)]))).ToList();
            var dispatch = rig.Dispatch();
            await Task.WhenAll([dispatch, .. deposits]);
            foreach (var (worker, held) in rig.Held.ToList())
                Assert.Equal(Reply.Ok, await rig.Send(worker, "WorkerStopped", new WorkerStoppedBody("x"), held));
            rig.Held.Clear();
        }
        Assert.Equal(240, (await rig.View()).Config.StoneDeposited);
    }
}
