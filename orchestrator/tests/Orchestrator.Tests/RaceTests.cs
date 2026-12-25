using Npgsql;

namespace Orchestrator.Tests;

/// <summary>
/// Transacciones de verdad a la vez contra la misma base: lo que protegen la fila del proyecto y el inbox. Lanzarlas
/// a la vez no basta para que se pisen, así que se retienen las escrituras en una tabla hasta que todas estén dentro:
/// cada una ya leyó lo que iba a leer antes de que ninguna termine.
/// </summary>
public class RaceTests(PostgresCluster cluster)
{
    private const int Rounds = 3;

    private static async Task<T[]> Overlapped<T>(Rig rig, string table, params Func<Task<T>>[] operations)
    {
        var token = TestContext.Current.CancellationToken;
        await using var connection = await rig.Db.OpenConnectionAsync(token);
        await using var transaction = await connection.BeginTransactionAsync(token);
        await using (var hold = new NpgsqlCommand($"LOCK TABLE {table} IN EXCLUSIVE MODE", connection, transaction))
            await hold.ExecuteNonQueryAsync(token);
        var running = operations.Select(Task.Run).ToArray();

        // Sesiones detenidas por la que retiene, directamente o detrás de otra detenida. Se mira desde fuera de su
        // transacción: dentro de ella pg_stat_activity no se actualiza.
        await using var blocked = rig.Db.CreateCommand(
            $"""
             WITH RECURSIVE waiting(pid) AS (
                 SELECT {connection.ProcessID}
                 UNION SELECT a.pid FROM pg_stat_activity a JOIN waiting w ON w.pid = ANY(pg_blocking_pids(a.pid)))
             SELECT count(*) - 1 FROM waiting
             """);
        for (var attempt = 0; (long)(await blocked.ExecuteScalarAsync(token))! + running.Count(t => t.IsCompleted) < operations.Length; attempt++)
        {
            Assert.True(attempt < 500, "las operaciones no llegaron a solaparse");
            await Task.Delay(20, token);
        }
        await transaction.CommitAsync(token);
        return await Task.WhenAll(running);
    }

    [Fact]
    public async Task SimultaneousDispatches_NeverShareASectorNorExceedTheActiveWorkers()
    {
        for (var round = 0; round < Rounds; round++)
        {
            await using var rig = await Rig.Create(cluster, 8, Rig.SmallArea(activeWorkers: 3));
            var notices = (await Overlapped(rig, "sectors", Enumerable.Range(0, 6)
                .Select(_ => new Func<Task<List<Notice>>>(() => rig.Engine.Dispatch(rig.Workers))).ToArray()))
                .SelectMany(n => n).ToList();
            Assert.Equal(3, notices.Count);
            Assert.Equal(3, notices.Select(n => ((TaskAssignedBody)n.Body).Sector).Distinct().Count());
            Assert.Equal(3, await rig.Count("SELECT count(*) FROM assignments WHERE ended_at IS NULL"));
        }
    }

    [Fact]
    public async Task TwoProjects_CanNeverBeActiveAtOnce()
    {
        for (var round = 0; round < Rounds; round++)
        {
            await using var rig = await Rig.Create(cluster, 0, start: false);
            var other = await rig.Engine.CreateProject(Rig.SmallArea());
            var started = await Overlapped(rig, "events", new[] { rig.Project, other }.Select(id => new Func<Task<bool>>(async () =>
            {
                try
                {
                    await rig.Engine.ChangeStatus(id, "start");
                    return true;
                }
                catch (ApiException e) when (e.Status == 409)
                {
                    return false;
                }
            })).ToArray());
            Assert.Single(started, ok => ok);
            Assert.Equal(1, await rig.Count("SELECT count(*) FROM projects WHERE status IN ('running','paused')"));
            // Y no depende del código: la base lo impide.
            var error = await Assert.ThrowsAsync<PostgresException>(() => rig.Execute("UPDATE projects SET status = 'paused'"));
            Assert.Equal("projects_one_active", error.ConstraintName);
        }
    }

    [Fact]
    public async Task SimultaneousCompletions_ClosingALayerOpenTheNextOneOnce()
    {
        for (var round = 0; round < Rounds; round++)
        {
            // Tres pisos de dos sectores: las dos últimas entregas del repaso cierran el primero.
            await using var rig = await Rig.Create(cluster, 2, Rig.Grid(2, 1, layers: 3));
            await rig.Dispatch();
            await rig.CompleteAll();
            await rig.Dispatch();
            var messages = rig.Workers.Select(w => (Worker: w,
                Message: rig.Message("TaskCompleted", new TaskCompletedBody(100, true), rig.Held[w]))).ToList();

            var replies = await Overlapped(rig, "layers", messages
                .Select(m => new Func<Task<Handled>>(() => rig.Send(m.Worker, m.Message))).ToArray());

            Assert.All(replies, r => Assert.Equal(Reply.Ok, r.Reply));
            var view = await rig.View();
            Assert.Equal(["verified", "mining", "locked"], view.Layers.Select(l => l.Status));
        }
    }

    [Fact]
    public async Task TheSameMessageTwiceAtOnce_IsAppliedOnceAndBothGetTheSameReply()
    {
        await using var rig = await Rig.Create(cluster, 2);
        for (var round = 0; round < Rounds; round++)
        {
            var deposit = rig.Message("DepositMade",
                new DepositMadeBody(rig.Project, [new ItemCount("minecraft:cobblestone", 1)]), id: $"repetido-{round}");
            var unknown = rig.Message("NoExiste", new HeartbeatBody(), id: $"desconocido-{round}");
            var replies = await Overlapped(rig, "workers",
                () => rig.Send(rig.Workers[0], deposit), () => rig.Send(rig.Workers[0], deposit),
                () => rig.Send(rig.Workers[1], unknown), () => rig.Send(rig.Workers[1], unknown));
            Assert.Equal([Reply.Ok, Reply.Ok], replies.Take(2).Select(r => r.Reply));
            Assert.Equal([Reply.Rejected("unknown_type"), Reply.Rejected("unknown_type")], replies.Skip(2).Select(r => r.Reply));
        }
        Assert.Equal(Rounds, await rig.Count("SELECT count(*) FROM deposits"));
    }

    [Fact]
    public async Task DepositsCrossingDispatches_DoNotDeadlockAndWarnOfTheQuotaOnce()
    {
        await using var rig = await Rig.Create(cluster, 8, Rig.SmallArea(quota: 1));
        for (var round = 0; round < Rounds; round++)
        {
            var messages = rig.Workers.Select(w => (Worker: w, Message: rig.Message("DepositMade",
                new DepositMadeBody(rig.Project, [new ItemCount("minecraft:stone", 1), new ItemCount("minecraft:cobblestone", 1)]))))
                .ToList();
            var deposits = messages.Select(m => new Func<Task<bool>>(async () =>
                (await rig.Send(m.Worker, m.Message)).Reply == Reply.Ok));
            var dispatches = Enumerable.Range(0, 4).Select(_ => new Func<Task<bool>>(async () =>
                await rig.Engine.Dispatch(rig.Workers) is not null));
            // La primera vuelta es la que puede avisar dos veces; los avisos se escriben en events.
            Assert.All(await Overlapped(rig, "events", [.. deposits, .. dispatches]), Assert.True);
        }
        Assert.Equal(16 * Rounds, await rig.Count("SELECT sum(count) FROM deposits"));
        Assert.Equal(1, await rig.Count("SELECT count(*) FROM events WHERE kind = 'quota_reached'"));
        Assert.Equal(8, await rig.Count("SELECT count(*) FROM assignments WHERE ended_at IS NULL"));
    }
}
