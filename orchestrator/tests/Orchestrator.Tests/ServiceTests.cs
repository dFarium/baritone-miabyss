using System.Diagnostics;
using System.Net;
using System.Net.Http.Json;
using System.Text;
using Npgsql;
using Orchestrator.Db;

namespace Orchestrator.Tests;

/// <summary>Validaciones, API, arranque y esquema.</summary>
public class ServiceTests(PostgresCluster cluster)
{
    private static CreateProjectRequest Area(int maxX = 63, int maxY = 11, int maxZ = 31) =>
        new("p", new Box(new Position(0, 0, 0), new Position(maxX, maxY, maxZ)));

    [Fact]
    public void Validation_RejectsIncoherentInput()
    {
        Assert.Empty(Planner.Validate(Area()));
        CreateProjectRequest[] invalid =
        [
            Area() with { Name = " " },
            Area(maxX: -1),
            Area(maxX: 62),
            Area(maxZ: 32),
            Area() with { LayerHeight = 0 },
            Area() with { SectorSize = -16 },
            Area() with { ActiveWorkers = 0 },
            Area() with { MaxBlocksPerSecond = 0 },
            Area() with { MaxBlocksPerSecond = 21 },
            Area() with { MaxBlocksPerSecond = double.NaN },
            Area() with { StoneQuota = 0 },
            Area() with { Storage = [new StorageLocation("oro", new Position(0, 0, 0), new Position(0, 0, 0))] },
            Area(maxX: 16 * 100_000 - 1, maxY: 4, maxZ: 31),
        ];
        Assert.All(invalid, request => Assert.NotEmpty(Planner.Validate(request)));
    }

    [Fact]
    public void Planner_SplitsFromTheTopAndKeepsTheRemainderLast()
    {
        var box = new Box(new Position(-16, -3, 32), new Position(15, 8, 47));
        Assert.Equal([new(0, 4, 8), new(1, -1, 3), new LayerPlan(2, -3, -2)], Planner.Layers(box, 5));
        Assert.Equal([new(0, 0, -16, 32, -1, 47), new SectorPlan(1, 0, 0, 32, 15, 47)], Planner.Sectors(box, 16));
    }

    [Fact]
    public async Task Api_ValidatesAndListensOnlyOnLoopback()
    {
        await using var service = await Service.Create(cluster);
        Assert.Equal("127.0.0.1", service.Address.Host);

        async Task<HttpStatusCode> Status(HttpMethod method, string path, string? json = null)
        {
            using var request = new HttpRequestMessage(method, path);
            if (json is not null) request.Content = new StringContent(json, Encoding.UTF8, "application/json");
            return (await service.Http.SendAsync(request, TestContext.Current.CancellationToken)).StatusCode;
        }

        Assert.Equal(HttpStatusCode.BadRequest, await Status(HttpMethod.Post, "/projects", "{}"));
        Assert.Equal(HttpStatusCode.BadRequest, await Status(HttpMethod.Post, "/projects", """{"name":"p","box":{"min":null,"max":null}}"""));
        Assert.Equal(HttpStatusCode.BadRequest, await Status(HttpMethod.Post, "/projects", "{no"));
        var bad = await service.Http.PostAsJsonAsync("/projects", Area(maxX: 10), TestContext.Current.CancellationToken);
        Assert.Equal(HttpStatusCode.BadRequest, bad.StatusCode);
        Assert.Contains("múltiplo", Assert.Single((await bad.Content.ReadFromJsonAsync<ErrorResponse>(TestContext.Current.CancellationToken))!.Errors));
        Assert.Equal(HttpStatusCode.NotFound, await Status(HttpMethod.Get, "/projects/1"));

        var project = await service.Post<ProjectView>("/projects", Area() with
        {
            Storage = [new StorageLocation("stone", new Position(1, 2, 3), new Position(1, 2, 4))],
        });
        Assert.Equal(("created", 3, 34560, 8), (project.Status, project.Layers.Count, project.Config.StoneQuota, project.Config.ActiveWorkers));
        Assert.Equal(new Position(1, 2, 4), Assert.Single(project.Config.Storage).Stand);

        Assert.Equal(HttpStatusCode.Conflict, await Status(HttpMethod.Post, $"/projects/{project.Id}/pause"));
        Assert.Equal(HttpStatusCode.BadRequest, await Status(HttpMethod.Put, $"/projects/{project.Id}/config", """{"activeWorkers":0}"""));
        Assert.Equal(HttpStatusCode.OK, await Status(HttpMethod.Put, $"/projects/{project.Id}/config", """{"activeWorkers":3}"""));
        Assert.Equal(3, (await service.Project(project.Id)).Config.ActiveWorkers);
        Assert.Equal(HttpStatusCode.Created, await Status(HttpMethod.Post, "/workers", """{"name":"a"}"""));
        Assert.Equal(HttpStatusCode.Conflict, await Status(HttpMethod.Post, "/workers", """{"name":"a"}"""));
        Assert.Equal(HttpStatusCode.BadRequest, await Status(HttpMethod.Post, "/workers", """{"name":""}"""));
    }

    [Fact]
    public async Task Token_IsReturnedOnceAndStoredOnlyAsHash()
    {
        await using var rig = await Rig.Create(cluster, 0);
        var created = await rig.Engine.CreateWorker("a");
        Assert.Equal(64, created.Token.Length);
        Assert.Equal(created.Id, await rig.Engine.Authenticate(created.Token));
        Assert.Null(await rig.Engine.Authenticate(created.Token.ToLowerInvariant()));
        Assert.Equal(1, await rig.Count($"SELECT count(*) FROM workers WHERE token_hash = sha256(convert_to('{created.Token}', 'UTF8'))"));
        Assert.Equal(0, await rig.Count($"SELECT count(*) FROM workers w WHERE w::text LIKE '%{created.Token}%'"));
    }

    [Fact]
    public async Task Schema_CanBeAppliedTwice()
    {
        await using var source = NpgsqlDataSource.Create(await cluster.NewDatabase());
        var files = typeof(Engine).Assembly.GetManifestResourceNames().Count(n => n.EndsWith(".sql"));
        Assert.Equal(files, await source.Migrate());
        Assert.Equal(0, await source.Migrate());
        var tables = await source.InTransaction(tx => tx.Query(
            "SELECT tablename::text FROM pg_tables WHERE schemaname = current_schema() ORDER BY 1", r => r.GetString(0)));
        Assert.Equal(
        [
            "assignments", "commands", "configuration_revisions", "deposits", "events", "inbox", "layers", "metric_samples",
            "projects", "schema_migrations", "sectors", "storage_locations", "worker_sessions", "workers",
        ], tables);
    }

    [Fact]
    public async Task WithoutConnectionString_TheProgramExplainsAndExits()
    {
        var info = new ProcessStartInfo("dotnet") { RedirectStandardError = true, RedirectStandardOutput = true };
        info.ArgumentList.Add(Path.Combine(AppContext.BaseDirectory, "Orchestrator.dll"));
        info.Environment.Remove("ORCHESTRATOR_DB");
        using var process = Process.Start(info)!;
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(30));
        try
        {
            var error = await process.StandardError.ReadToEndAsync(timeout.Token);
            await process.WaitForExitAsync(timeout.Token);
            Assert.Equal(1, process.ExitCode);
            Assert.Contains("ORCHESTRATOR_DB", error);
        }
        finally
        {
            if (!process.HasExited) process.Kill();
        }
    }
}
