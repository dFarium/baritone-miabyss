namespace Orchestrator.Tests;

/// <summary>La rampa al fondo (docs/08): el trazado y su reparto como piso previo.</summary>
public class RampTests(PostgresCluster cluster)
{
    private static Box Area(int side, int height) => new(new Position(10, 100, 20), new Position(10 + side - 1, 100 + height - 1, 20 + side - 1));

    [Theory]
    [InlineData("north", 4, 20)]
    [InlineData("south", 16, 20)]
    [InlineData("east", 16, 100)]
    [InlineData("west", 5, 31)]
    [InlineData("north", 128, 5)]
    public void Plan_GoesDownOneBlockPerContiguousStepWithoutCuttingAnyStep(string side, int length, int height)
    {
        var box = Area(length, height);
        var points = Ramp.Plan(box, side);

        Assert.Equal(height, points.Count);
        Assert.Equal((box.Max.Y, box.Min.Y), (points[0].Y, points[^1].Y));
        foreach (var (from, to) in points.Zip(points.Skip(1)))
        {
            Assert.Equal(from.Y - 1, to.Y);
            Assert.Equal(1, Math.Abs(from.X - to.X) + Math.Abs(from.Z - to.Z));
        }
        // Nada de lo que se despeja es el apoyo de un peldaño.
        var cleared = points.SelectMany(p => Enumerable.Range(p.Y, Ramp.Height).Select(y => new Position(p.X, y, p.Z))).ToHashSet();
        Assert.Equal(height * Ramp.Height, cleared.Count);
        Assert.All(points, p => Assert.DoesNotContain(p with { Y = p.Y - 1 }, cleared));
        // Por fuera del área, en las dos primeras filas, y sin pasarse del lado.
        var alongX = side is "north" or "south";
        var edge = side switch { "north" => box.Min.Z, "south" => box.Max.Z, "west" => box.Min.X, _ => box.Max.X };
        Assert.All(points, p =>
        {
            Assert.InRange(alongX ? p.X : p.Z, alongX ? box.Min.X : box.Min.Z, alongX ? box.Max.X : box.Max.Z);
            var out_ = side is "north" or "west" ? edge - (alongX ? p.Z : p.X) : (alongX ? p.Z : p.X) - edge;
            Assert.InRange(out_, 1, 2);
        });
    }

    [Fact]
    public void Plan_TurnsAsManyTimesAsItNeeds()
    {
        var box = Area(4, 20);
        // Cada vuelta usa la segunda fila en dos peldaños; con lados de 4 salen varias.
        var outer = Ramp.Plan(box, "north").Count(p => p.Z == box.Min.Z - 2);
        Assert.True(outer >= 6, $"{outer}");
        Assert.Equal(
            [new Position(13, 116, 19), new Position(13, 115, 18), new Position(12, 114, 18), new Position(12, 113, 19)],
            Ramp.Plan(box, "north").Skip(3).Take(4));
    }

    [Fact]
    public async Task ProjectWithoutRamp_HasNoExtraLayer()
    {
        await using var rig = await Rig.Create(cluster, 1, Rig.Grid(1, 1), start: false);
        var view = await rig.View();
        Assert.Equal([0], view.Layers.Select(l => l.Number));
        Assert.Null(view.Config.Ramp);
    }

    [Fact]
    public async Task Ramp_IsAPreviousLayerThatMustBeVerifiedBeforeTheFirstFloor()
    {
        var request = Rig.Grid(1, 2) with { Ramp = new RampRequest("west") };
        await using var rig = await Rig.Create(cluster, 2, request);
        var view = await rig.View();
        Assert.Equal([-1, 0], view.Layers.Select(l => l.Number));
        Assert.Equal(("mining", "locked"), (view.Layers[0].Status, view.Layers[1].Status));
        Assert.Equal(Ramp.Plan(request.Box, "west"), view.Config.Ramp);

        var notice = Assert.Single(await rig.Dispatch());
        var task = (TaskAssignedBody)notice.Body;
        Assert.Equal((-1, true, "mine"), (task.Layer, task.Ramp, task.Kind));
        Assert.Equal(Ramp.Bounds(view.Config.Ramp!), task.Box);
        // Al reconectar se entrega igual.
        Assert.Equal(true, (await rig.Register(notice.WorkerId)).Welcome.Assignment?.Task.Ramp);

        await rig.Complete(notice.WorkerId);
        var verify = Assert.Single(await rig.Dispatch());
        Assert.Equal((-1, "verify"), (((TaskAssignedBody)verify.Body).Layer, ((TaskAssignedBody)verify.Body).Kind));
        await rig.Complete(verify.WorkerId, clean: true);

        var floor = await rig.Dispatch();
        Assert.Equal(2, floor.Count);
        Assert.All(floor, n => Assert.Null(((TaskAssignedBody)n.Body).Ramp));
        Assert.All(floor, n => Assert.Equal(0, ((TaskAssignedBody)n.Body).Layer));
    }

    [Fact]
    public async Task Ramp_CountsItsClearedCellsAndNotItsBoundingBox()
    {
        await using var rig = await Rig.Create(cluster, 1, Rig.Grid(1, 1) with { Ramp = new RampRequest("north") });
        var dashboard = await rig.Engine.Dashboard(new HashSet<long>());
        // Cinco peldaños de tres casillas y el piso de 16 × 16 × 5.
        Assert.Equal(15 + 1280, dashboard.Project!.Progress.TotalBlocks);
        await rig.Dispatch();
        Assert.Equal(15, (await rig.Engine.Dashboard(new HashSet<long>())).Workers[0].SectorBlocks);
    }

    [Theory]
    [InlineData("up", 16)]
    [InlineData("north", 2)]
    public async Task Ramp_RejectsAnUnknownSideOrAShortOne(string side, int size)
    {
        await using var rig = await Rig.Create(cluster, 1, Rig.Grid(1, 1), start: false);
        var request = new CreateProjectRequest("mala", new Box(new Position(0, 0, 0), new Position(size - 1, 4, size - 1)),
            SectorSize: size, Ramp: new RampRequest(side));
        var error = await Assert.ThrowsAsync<ApiException>(() => rig.Engine.CreateProject(request));
        Assert.Contains("ramp", error.Message);
    }
}
