using System.Net;
using System.Net.Http.Json;

namespace Orchestrator.Tests;

/// <summary>Corrección de sitios y accesos, y la lista de servidores permitidos.</summary>
public class ConfigTests(PostgresCluster cluster)
{
    private static StorageLocation Site(string category, int x) => new(category, new Position(x, 0, 40), new Position(x, 0, 41));

    private static Box Access(int x) => new(new Position(x, 0, -3), new Position(x, 1, -1));

    private static async Task<int> Status(Func<Task> action) => (await Assert.ThrowsAsync<ApiException>(action)).Status;

    [Fact]
    public async Task Sites_AreReplacedOnlyBeforeStartingOrWhilePaused()
    {
        var area = Rig.SmallArea() with { Storage = [Site("stone", 1)], Openings = [Access(1)] };
        await using var rig = await Rig.Create(cluster, 2, area, start: false);
        Task<(ProjectConfig Config, List<Notice> Notices)> Put(UpdateConfigRequest request) =>
            rig.Engine.UpdateConfig(rig.Project, request);

        var (config, notices) = await Put(new UpdateConfigRequest(Storage: [Site("stone", 5), Site("food", 7)]));
        Assert.Equal(2, config.Revision);
        Assert.Equal([Site("stone", 5), Site("food", 7)], config.Storage);
        Assert.Equal([Access(1)], config.Openings);
        // Sin iniciar no le afecta a nadie.
        Assert.Empty(notices);

        await rig.Engine.ChangeStatus(rig.Project, "start");
        foreach (var request in new[]
                 {
                     new UpdateConfigRequest(Storage: []), new UpdateConfigRequest(Openings: []),
                     new UpdateConfigRequest(Server: ""),
                 })
            Assert.Equal(409, await Status(() => Put(request)));
        // Las cadencias y cuotas sí se ajustan en marcha.
        Assert.Equal(3, (await Put(new UpdateConfigRequest(ActiveWorkers: 1))).Config.Revision);

        await rig.Engine.ChangeStatus(rig.Project, "pause");
        foreach (var request in new[]
                 {
                     new UpdateConfigRequest(Storage: [Site("oro", 1)]),
                     new UpdateConfigRequest(Storage: [Site("lava", 1)]),
                     new UpdateConfigRequest(Openings: [new Box(new Position(1, 0, 0), new Position(0, 0, 0))]),
                     // Un fallo en una parte no deja aplicada la otra.
                     new UpdateConfigRequest(Storage: [], Server: "no.esta"),
                 })
            Assert.Equal(400, await Status(() => Put(request)));
        var untouched = (await rig.Engine.GetProject(rig.Project)).Config;
        Assert.Equal((3, 2, 1), (untouched.Revision, untouched.Storage.Count, untouched.Openings.Count));

        (config, notices) = await Put(new UpdateConfigRequest(Openings: []));
        Assert.Equal((4, 2, 0), (config.Revision, config.Storage.Count, config.Openings.Count));
        Assert.Equal(2, notices.Count);
        Assert.All(notices, n => Assert.Equal(("ConfigurationChanged", 0), (n.Type, ((ProjectConfig)n.Body).Openings.Count)));
    }

    [Theory]
    [InlineData(-224, 224, true)]
    [InlineData(-225, -200, false)]
    [InlineData(200, 225, false)]
    public void Heights_WhereTheMapRepeatsBlocksAreRejected(int bottom, int top, bool valid)
    {
        var request = new CreateProjectRequest("área", new Box(new Position(0, bottom, 0), new Position(15, top, 15)));
        Assert.Equal(valid, Planner.Validate(request).Count == 0);
        Assert.Equal(valid, Planner.ValidateSites(
            [new StorageLocation("stone", new Position(0, bottom, 0), new Position(1, top, 0))], null).Count == 0);
    }

    [Fact]
    public async Task Servers_OnlyListedOnesCanBeChosenAndTheOnesInUseStay()
    {
        await using var rig = await Rig.Create(cluster, 1, start: false);
        var engine = rig.Engine;
        Assert.Equal(["127.0.0.1"], await engine.ListServers());
        Assert.Equal(["127.0.0.1", "play.ejemplo.net:25565"], await engine.AddServer(" Play.Ejemplo.NET:25565 "));
        foreach (var bad in new[] { "", "con espacio", "a..b", "host:0", "host:70000", "host:", "[::1]", "http://x" })
            Assert.Equal(400, await Status(() => engine.AddServer(bad)));
        Assert.Equal(409, await Status(() => engine.AddServer("play.ejemplo.net:25565")));
        Assert.Equal(409, await Status(() => engine.RemoveServer("127.0.0.1")));
        Assert.Equal(404, await Status(() => engine.RemoveServer("otro")));

        Assert.Equal(400, await Status(() => engine.CreateProject(Rig.SmallArea() with { Server = "otro" })));
        var id = await engine.CreateProject(Rig.SmallArea() with { Server = "PLAY.ejemplo.net:25565" });
        Assert.Equal("play.ejemplo.net:25565", (await engine.GetProject(id)).Config.Server);
        Assert.Equal(409, await Status(() => engine.RemoveServer("play.ejemplo.net:25565")));
        // Sin servidor de destino deja de estar en uso.
        Assert.Null((await engine.UpdateConfig(id, new UpdateConfigRequest(Server: ""))).Config.Server);
        await engine.UpdateConfig(id, new UpdateConfigRequest(Server: "play.ejemplo.net:25565"));
        await engine.ChangeStatus(id, "stop");
        Assert.Equal(["127.0.0.1"], await engine.RemoveServer("play.ejemplo.net:25565"));
    }

    [Fact]
    public async Task Servers_AreManagedOverTheApi()
    {
        await using var service = await Service.Create(cluster);
        var added = await service.Http.PostAsJsonAsync("/servers", new ServerRequest("mina.local:25566"));
        Assert.Equal(HttpStatusCode.Created, added.StatusCode);
        Assert.Equal(["127.0.0.1", "mina.local:25566"], await service.Http.GetFromJsonAsync<List<string>>("/servers"));
        var removed = await service.Http.DeleteAsync("/servers/mina.local:25566");
        Assert.Equal(["127.0.0.1"], await removed.Content.ReadFromJsonAsync<List<string>>());
    }
}
