using System.Diagnostics;
using System.Net;
using System.Net.Http.Json;
using System.Text;
using Microsoft.EntityFrameworkCore;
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
            Area() with { CobbleQuota = 0 },
            Area() with { Storage = [new StorageLocation("oro", new Position(0, 0, 0), new Position(0, 0, 0))] },
            Area(maxX: 16 * 100_000 - 1, maxY: 4, maxZ: 31),
            Area() with { Openings = [new Box(new Position(1, 0, 0), new Position(0, 0, 0))] },
            Area() with { Openings = [null!] },
        ];
        Assert.All(invalid, request => Assert.NotEmpty(Planner.Validate(request)));
    }

    [Fact]
    public void Planner_AllowsOneLavaStationNextToSomeStoneChest()
    {
        var stone = new StorageLocation("stone", new Position(0, 0, -4), new Position(0, 0, -3));
        var lava = new StorageLocation("lava", new Position(5, 0, -4), new Position(5, 0, -2));
        Assert.Empty(Planner.Validate(Area() with { Storage = [stone, lava] }));
        StorageLocation[][] invalid =
        [
            [lava],
            [stone, lava, lava with { Chest = new Position(9, 0, -4) }],
            [stone, lava with { Stand = lava.Chest }],
            [stone, lava with { Stand = new Position(5, 1, -4) }],
        ];
        Assert.All(invalid, storage => Assert.NotEmpty(Planner.Validate(Area() with { Storage = storage })));
    }

    [Fact]
    public void Planner_AllowsOneCraftingTableWithoutOtherStorage()
    {
        var table = new StorageLocation("crafting", new Position(-1, 0, -2), new Position(0, 0, -2));
        Assert.Empty(Planner.Validate(Area() with { Storage = [table] }));
        StorageLocation[][] invalid =
        [
            [table, table with { Chest = new Position(9, 0, -4) }],
            [table with { Stand = table.Chest }],
        ];
        Assert.All(invalid, storage => Assert.NotEmpty(Planner.Validate(Area() with { Storage = storage })));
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
        Assert.Equal(34560, project.Config.CobbleQuota);
        Assert.Equal(new Position(1, 2, 4), Assert.Single(project.Config.Storage).Stand);
        var burning = await service.Post<ProjectView>("/projects", Area() with
        {
            Storage =
            [
                new StorageLocation("stone", new Position(1, 2, 3), new Position(1, 2, 4)),
                new StorageLocation("lava", new Position(6, 2, 3), new Position(6, 2, 5)),
            ],
        });
        Assert.Equal(["stone", "lava"], burning.Config.Storage.Select(s => s.Category));
        // La base admite la categoría de la mesa de trabajo.
        var compacting = await service.Post<ProjectView>("/projects", Area() with
        {
            Storage = [new StorageLocation("crafting", new Position(6, 2, 3), new Position(6, 2, 4))],
        });
        Assert.Equal("crafting", Assert.Single(compacting.Config.Storage).Category);
        // Sin decir nada, las paredes se parchan y no hay accesos.
        Assert.Equal((true, 0), (project.Config.RepairWalls, project.Config.Openings.Count));
        var door = new Box(new Position(0, 0, -1), new Position(2, 2, -1));
        var walled = await service.Post<ProjectView>("/projects", Area() with { RepairWalls = false, Openings = [door] });
        Assert.False(walled.Config.RepairWalls);
        Assert.Equal(door, Assert.Single(walled.Config.Openings));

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
        await source.Migrate();
        await source.Migrate();
        var schema = new NpgsqlConnectionStringBuilder(source.ConnectionString).SearchPath;
        await using var context = new OrchestratorContext(OrchestratorContext.Options(source, schema));
        Assert.Equal(context.Database.GetMigrations(), await context.Database.GetAppliedMigrationsAsync(TestContext.Current.CancellationToken));
        var tables = new List<string>();
        await using (var command = source.CreateCommand(
                         "SELECT tablename::text FROM pg_tables WHERE schemaname = current_schema() ORDER BY 1"))
        await using (var reader = await command.ExecuteReaderAsync(TestContext.Current.CancellationToken))
            while (await reader.ReadAsync(TestContext.Current.CancellationToken))
                tables.Add(reader.GetString(0));
        Assert.Equal(
        [
            "allowed_servers", "assignments", "commands", "configuration_revisions", "deposits", "dispatch_log", "events", "inbox", "layers", "metric_samples",
            "project_openings", "projects", "schema_migrations", "sectors", "storage_locations", "worker_sessions", "workers",
        ], tables);
    }

    /// <param name="ownSchema">El esquema activo lo da search_path en la cadena de conexión.</param>
    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task Schema_IsAppliedOnceWhenTwoStartAtTheSameTime(bool ownSchema)
    {
        var builder = new NpgsqlConnectionStringBuilder(await cluster.NewDatabase());
        if (ownSchema && builder.SearchPath is null)
        {
            await using var admin = NpgsqlDataSource.Create(builder.ConnectionString);
            await using var create = admin.CreateCommand("CREATE SCHEMA propio");
            await create.ExecuteNonQueryAsync(TestContext.Current.CancellationToken);
            builder.SearchPath = "propio";
        }
        for (var round = 0; round < 2; round++)
        {
            await using var first = NpgsqlDataSource.Create(builder.ConnectionString);
            await using var second = NpgsqlDataSource.Create(builder.ConnectionString);
            await Task.WhenAll(Task.Run(first.Migrate), Task.Run(second.Migrate));
        }
        await using var source = NpgsqlDataSource.Create(builder.ConnectionString);
        await using var count = source.CreateCommand(
            "SELECT count(*) FROM pg_tables WHERE schemaname = current_schema() AND tablename IN ('projects','schema_migrations')");
        Assert.Equal(2L, await count.ExecuteScalarAsync(TestContext.Current.CancellationToken));
    }

    [Fact]
    public async Task Schema_IsNotAppliedToADatabaseThatDoesNotExist()
    {
        var builder = new NpgsqlConnectionStringBuilder(await cluster.NewDatabase()) { SearchPath = null };
        builder.Database = "nombre_mal_escrito";
        await using var source = NpgsqlDataSource.Create(builder.ConnectionString);
        var error = await Assert.ThrowsAsync<PostgresException>(source.Migrate);
        Assert.Equal(PostgresErrorCodes.InvalidCatalogName, error.SqlState);
        Assert.Contains("nombre_mal_escrito", error.MessageText);
        await Assert.ThrowsAsync<PostgresException>(source.Migrate); // sigue sin existir
    }

    /// <summary>Todo el acceso a datos va por EF: en src/ no se escribe SQL a mano (salvo lo que lleve la migración).</summary>
    [Fact]
    public void Source_HasNoHandWrittenSql()
    {
        var folder = new DirectoryInfo(AppContext.BaseDirectory);
        while (!File.Exists(Path.Combine(folder!.FullName, "Orchestrator.slnx"))) folder = folder.Parent;
        var files = Directory.GetFiles(Path.Combine(folder.FullName, "src"), "*.cs", SearchOption.AllDirectories)
            .Where(f => !f.Split(Path.DirectorySeparatorChar).Any(part => part is "bin" or "obj" or "Migrations")).ToList();
        Assert.NotEmpty(files);
        string[] forbidden =
        [
            "FromSql", "ExecuteSql", "SqlQuery", "NpgsqlCommand", "NpgsqlBatch", "CreateCommand", "CreateBatch",
        ];
        Assert.Empty(from file in files
                     let code = File.ReadAllText(file)
                     from word in forbidden
                     where code.Contains(word, StringComparison.Ordinal)
                     select $"{Path.GetFileName(file)}: {word}");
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
