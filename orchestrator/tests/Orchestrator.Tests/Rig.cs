using System.Text.Json;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.Extensions.Logging.Abstractions;
using Npgsql;
using Orchestrator.Db;

namespace Orchestrator.Tests;

public record Held(long Assignment, int Generation, TaskAssignedBody Task)
{
    public (int Layer, int Ix, int Iz) Place => (Task.Layer, Task.Sector.Ix, Task.Sector.Iz);
}

/// <summary>Maneja el motor directamente, sin transporte: las reglas se prueban aquí.</summary>
public sealed class Rig : IAsyncDisposable
{
    public FakeClock Clock { get; } = new();
    public NpgsqlDataSource Db { get; private set; } = null!;
    public Engine Engine { get; private set; } = null!;
    public long Project { get; private set; }
    public List<long> Workers { get; } = [];
    public Dictionary<long, Held> Held { get; } = [];
    private readonly Dictionary<long, long> sessions = [];
    private string connectionString = "";
    private long seq;

    /// <summary>64 × 32 × 12: tres pisos (5, 5 y 2) de ocho sectores.</summary>
    public static CreateProjectRequest SmallArea(int width = 64, int activeWorkers = 8, int quota = 34560) => new(
        "prueba", new Box(new Position(0, 0, 0), new Position(width - 1, 11, 31)),
        ActiveWorkers: activeWorkers, StoneQuota: quota, CobbleQuota: quota);

    /// <summary>Un solo piso de sectores de 16 × 16, para montar formas concretas.</summary>
    public static CreateProjectRequest Grid(int columns, int rows, int layers = 1, int activeWorkers = 8) => new(
        "rejilla", new Box(new Position(0, 0, 0), new Position(columns * 16 - 1, layers * 5 - 1, rows * 16 - 1)),
        ActiveWorkers: activeWorkers);

    /// <summary>Da por excavados esos sectores del primer piso y deja al worker en uno.</summary>
    public async Task Place(long worker, (int Ix, int Iz) at, params (int Ix, int Iz)[] excavated)
    {
        foreach (var (ix, iz) in excavated)
            await Execute("UPDATE sectors SET status = 'mined' WHERE ix = $1 AND iz = $2 AND layer_id = (SELECT id FROM layers WHERE project_id = $3 AND number = 0)",
                ix, iz, Project);
        await Execute("UPDATE workers SET last_layer = (SELECT id FROM layers WHERE project_id = $1 AND number = 0), last_ix = $2, last_iz = $3 WHERE id = $4",
            Project, at.Ix, at.Iz, worker);
    }

    public async Task Execute(string sql, params object[] args)
    {
        await using var command = Db.CreateCommand(sql);
        foreach (var value in args) command.Parameters.Add(new NpgsqlParameter { Value = value });
        await command.ExecuteNonQueryAsync();
    }

    public static async Task<Rig> Create(PostgresCluster cluster, int workers, CreateProjectRequest? request = null, bool start = true)
    {
        var rig = new Rig { connectionString = await cluster.NewDatabase() };
        rig.Restart();
        await rig.Db.Migrate();
        for (var i = 0; i < workers; i++)
            rig.Workers.Add((await rig.Engine.CreateWorker($"w{i + 1}")).Id);
        rig.Project = await rig.Engine.CreateProject(request ?? SmallArea());
        if (start) await rig.Engine.ChangeStatus(rig.Project, "start");
        foreach (var worker in rig.Workers) await rig.Register(worker);
        return rig;
    }

    /// <summary>Motor y conexiones nuevos sobre la misma base, como al reiniciar el proceso.</summary>
    public void Restart()
    {
        Db?.Dispose();
        Db = NpgsqlDataSource.Create(connectionString);
        var factory = new PooledDbContextFactory<OrchestratorContext>(OrchestratorContext.Options(Db));
        Engine = new Engine(factory, Clock, new OrchestratorOptions { ConnectionString = connectionString }, NullLogger<Engine>.Instance);
    }

    public async Task<Registration> Register(long worker)
    {
        var registration = await Engine.Register(worker);
        sessions[worker] = registration.SessionId;
        return registration;
    }

    public async Task<List<Notice>> Dispatch(params long[] except)
    {
        var notices = await Engine.Dispatch(Workers.Except(except).ToList());
        foreach (var n in notices)
            Held[n.WorkerId] = new Held(n.Assignment!.Value, n.Generation!.Value, (TaskAssignedBody)n.Body);
        return notices;
    }

    public Envelope Message(string type, object body, Held? held = null, string? id = null, long? atSeq = null) => new(
        1, id ?? Guid.NewGuid().ToString("N"), atSeq ?? ++seq, type,
        JsonSerializer.SerializeToElement(body, body.GetType(), Protocol.Json), held?.Assignment, held?.Generation);

    public Task<Handled> Send(long worker, Envelope message) => Engine.Handle(worker, sessions[worker], message);

    public async Task<Reply> Send(long worker, string type, object body, Held? held = null) =>
        (await Send(worker, Message(type, body, held))).Reply;

    public Task<Reply> Heartbeat(long worker, Held? held = null) =>
        Send(worker, "Heartbeat", new HeartbeatBody(), held ?? Held.GetValueOrDefault(worker));

    public async Task<Reply> Complete(long worker, bool clean = true)
    {
        var held = Held[worker];
        var reply = await Send(worker, "TaskCompleted",
            new TaskCompletedBody(100, held.Task.Kind == "verify" ? clean : null), held);
        if (reply == Reply.Ok) Held.Remove(worker);
        return reply;
    }

    public async Task CompleteAll()
    {
        foreach (var worker in Held.Keys.Order().ToList())
            Assert.Equal(Reply.Ok, await Complete(worker));
    }

    /// <summary>Reparte y completa hasta que no quede trabajo.</summary>
    public async Task Finish()
    {
        for (var round = 0; round < 200; round++)
        {
            await Dispatch();
            if (Held.Count == 0) return;
            await CompleteAll();
        }
        Assert.Fail("el proyecto no termina");
    }

    public Task<ProjectView> View() => Engine.GetProject(Project);

    public async Task<SectorView> Sector((int Layer, int Ix, int Iz) place) =>
        (await View()).Layers[place.Layer].Sectors.Single(s => s.Ix == place.Ix && s.Iz == place.Iz);

    public async Task<long> Count(string sql)
    {
        await using var command = Db.CreateCommand(sql);
        return await command.ExecuteScalarAsync() is { } value and not DBNull ? Convert.ToInt64(value) : 0;
    }

    public async ValueTask DisposeAsync() => await Db.DisposeAsync();
}
