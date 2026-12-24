namespace Orchestrator.Tests;

/// <summary>Muchas corridas al azar sobre el motor: nunca se traban y todo lo repartido era alcanzable.</summary>
public class RandomRunTests(PostgresCluster cluster)
{
    private const int Seeds = 48;
    private static readonly (int Columns, int Rows)[] Shapes = [(8, 1), (1, 8), (4, 2), (3, 3), (12, 1), (5, 2), (2, 2), (1, 1)];

    private sealed class Bot
    {
        public int Remaining;
        public int Down; // ticks que le faltan para volver; -1: no vuelve
        public (int Layer, SectorRef Sector)? Last;
    }

    [Fact]
    public async Task EightWorkers_WithRandomDurationsAndCrashes_NeverGetStuck()
    {
        // Cuatro tandas a la vez, cada una con su base, para que la suite no se alargue.
        const int lanes = 4;
        var crashes = await Task.WhenAll(Enumerable.Range(0, lanes).Select(async lane =>
        {
            await using var rig = await Rig.Create(cluster, 8, Rig.Grid(2, 1), start: false);
            var total = 0;
            for (var seed = lane; seed < Seeds; seed += lanes)
                total += await Run(rig, seed);
            return total;
        }));
        Assert.True(crashes.Sum() > Seeds, $"solo {crashes.Sum()} caídas: la prueba no está ejercitando nada");
    }

    private static async Task<int> Run(Rig rig, int seed)
    {
        var random = new Random(seed);
        var (columns, rows) = Shapes[seed % Shapes.Length];
        var project = await rig.Engine.CreateProject(Rig.Grid(columns, rows, layers: 3, activeWorkers: random.Next(1, 9)));
        await rig.Engine.ChangeStatus(project, "start");
        rig.Held.Clear();
        var bots = rig.Workers.ToDictionary(w => w, _ => new Bot());
        foreach (var worker in rig.Workers) await rig.Register(worker);
        var crashes = 0;

        var view = await rig.Engine.GetProject(project);
        for (var tick = 1; view.Status != "completed"; tick++)
        {
            Assert.True(tick < 3000, $"semilla {seed}: sin terminar. {Describe(view, bots)}");

            var down = bots.Where(b => b.Value.Down != 0).Select(b => b.Key).ToArray();
            var notices = await rig.Dispatch(down);
            foreach (var notice in notices)
            {
                var task = (TaskAssignedBody)notice.Body;
                var bot = bots[notice.WorkerId];
                Assert.True(Allowed(view, bot.Last, task), $"semilla {seed}: {task.Sector} fuera de alcance. {Describe(view, bots)}");
                bot.Last = (task.Layer, task.Sector);
                bot.Remaining = random.Next(1, 8);
            }
            // Sin nada en marcha, sin nadie por volver y sin reparto: el proyecto se ha quedado trabado.
            if (notices.Count == 0 && view.Layers.SelectMany(l => l.Sectors).All(s => s.WorkerId is null) && bots.Values.All(b => b.Down <= 0))
                Assert.Fail($"semilla {seed}: trabado. {Describe(view, bots)}");

            rig.Clock.Advance(1);
            foreach (var (worker, bot) in bots)
            {
                if (bot.Down > 0 && --bot.Down == 0)
                {
                    var current = (await rig.Register(worker)).Welcome.Assignment;
                    if (current is null) rig.Held.Remove(worker);
                }
                if (bot.Down != 0) continue;
                if (random.NextDouble() < 0.02 && bots.Values.Count(b => b.Down >= 0) > 1)
                {
                    crashes++;
                    bot.Down = random.Next(4) == 0 ? -1 : random.Next(2, 30);
                    continue;
                }
                if (!rig.Held.ContainsKey(worker)) continue;
                if (--bot.Remaining <= 0)
                {
                    var reply = await rig.Complete(worker, clean: random.NextDouble() < 0.85);
                    if (reply != Reply.Ok) rig.Held.Remove(worker);
                }
                else if (tick % 4 == 0 && await rig.Heartbeat(worker) != Reply.Ok)
                    rig.Held.Remove(worker);
            }
            foreach (var (worker, bot) in bots)
                if (bot.Down == -1) rig.Held.Remove(worker); // lo suyo lo libera el vencimiento
            await rig.Engine.Sweep();
            view = await rig.Engine.GetProject(project);
        }
        return crashes;
    }

    /// <summary>La regla, comprobada aparte del motor: se extiende la zona despejada hasta que no crece.</summary>
    private static bool Allowed(ProjectView view, (int Layer, SectorRef Sector)? last, TaskAssignedBody task)
    {
        if (last is not { } from || from.Layer != task.Layer || from.Sector == task.Sector) return true;
        var excavated = view.Layers[task.Layer].Sectors
            .Where(s => s.Status is "mined" or "verifying" or "verified")
            .Select(s => new SectorRef(s.Ix, s.Iz)).ToHashSet();
        static bool Touch(SectorRef a, SectorRef b) => Math.Abs(a.Ix - b.Ix) + Math.Abs(a.Iz - b.Iz) == 1;

        var zone = excavated.Where(s => s == from.Sector || Touch(s, from.Sector)).ToHashSet();
        for (var grew = true; grew;)
        {
            var more = excavated.Where(s => !zone.Contains(s) && zone.Any(z => Touch(z, s))).ToList();
            zone.UnionWith(more);
            grew = more.Count > 0;
        }
        return zone.Any(z => Touch(z, task.Sector));
    }

    private static string Describe(ProjectView view, Dictionary<long, Bot> bots) =>
        string.Join(" | ", view.Layers.Select(l => $"piso {l.Number} {l.Status}: " +
            string.Join(' ', l.Sectors.Select(s => $"({s.Ix},{s.Iz}){s.Status}")))) +
        " || " + string.Join(' ', bots.Select(b => $"w{b.Key}[{b.Value.Down} {b.Value.Last?.Layer}{b.Value.Last?.Sector}]"));
}
