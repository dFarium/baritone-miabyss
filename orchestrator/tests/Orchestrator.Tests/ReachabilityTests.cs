namespace Orchestrator.Tests;

/// <summary>Tras excavar, el worker queda en un pozo: solo puede seguir por lo ya despejado a su nivel.</summary>
public class ReachabilityTests(PostgresCluster cluster)
{
    private static (int, int) Where(Held held) => (held.Task.Sector.Ix, held.Task.Sector.Iz);

    [Fact]
    public void Reachable_GoesThroughExcavatedSidesOnly()
    {
        // x . m o   (x: el suyo, excavado; m: excavándose; o: excavado)
        // . . . .
        var layer = new Dictionary<SectorRef, string>();
        for (var ix = 0; ix < 4; ix++)
        for (var iz = 0; iz < 2; iz++)
            layer[new(ix, iz)] = "pending";
        layer[new(0, 0)] = "verified";
        layer[new(2, 0)] = "mining";
        layer[new(3, 0)] = "mined";

        SectorRef[] near = [new(0, 0), new(0, 1), new(1, 0)];
        Assert.Equal(near.ToHashSet(), Planner.Reachable(layer, new(0, 0))); // ni en diagonal ni a través de 'mining'

        layer[new(2, 0)] = "mined";
        layer[new(1, 0)] = "verifying";
        Assert.Contains(new SectorRef(3, 0), Planner.Reachable(layer, new(0, 0)));
        Assert.Contains(new SectorRef(3, 1), Planner.Reachable(layer, new(0, 0)));

        // Desde uno a medias se parte igual, pero solo cuenta tocar algo excavado.
        layer[new(0, 0)] = "pending";
        Assert.Contains(new SectorRef(0, 0), Planner.Reachable(layer, new(0, 0)));
        Assert.DoesNotContain(new SectorRef(0, 1), Planner.Reachable(layer, new(0, 0)));
        Assert.Contains(new SectorRef(1, 1), Planner.Reachable(layer, new(0, 0)));
    }

    [Fact]
    public async Task SeparateZones_GetNothingOutOfReachUntilTheyJoin()
    {
        await using var rig = await Rig.Create(cluster, 3, Rig.Grid(7, 1));
        var (left, right, digger) = (rig.Workers[0], rig.Workers[1], rig.Workers[2]);
        await rig.Place(left, (0, 0), (0, 0));
        await rig.Place(right, (6, 0), (6, 0));
        await rig.Place(digger, (6, 0));
        await rig.Dispatch(left, right);
        Assert.Equal((5, 0), Where(rig.Held[digger]));

        // Quedan libres 1 a 4, pero entre ellos y el de la derecha hay un sector a medio excavar.
        var notice = Assert.Single(await rig.Dispatch());
        Assert.Equal((left, (1, 0)), (notice.WorkerId, Where(rig.Held[left])));
        Assert.False(rig.Held.ContainsKey(right));

        await rig.Complete(digger);
        await rig.Dispatch(left, digger);
        Assert.Equal((4, 0), Where(rig.Held[right]));
    }

    [Fact]
    public async Task WorkerStillAbove_CanTakeAnySector()
    {
        await using var rig = await Rig.Create(cluster, 2, Rig.Grid(7, 1, layers: 2));
        var (below, above) = (rig.Workers[0], rig.Workers[1]);
        await rig.Place(below, (0, 0), (0, 0));
        await rig.Dispatch(above);
        Assert.Equal((1, 0), Where(rig.Held[below]));
        await rig.Dispatch();
        Assert.Equal((2, 0), Where(rig.Held[above])); // lejos de lo excavado, pero llega cayendo

        // Al abrirse el piso siguiente todos vuelven a estar arriba de él.
        await rig.Finish();
        Assert.Equal("completed", (await rig.View()).Status);
    }

    [Fact]
    public async Task ReleasedSector_GoesBackToItsWorker()
    {
        await using var rig = await Rig.Create(cluster, 1, Rig.Grid(5, 5));
        var worker = rig.Workers[0];
        await rig.Place(worker, (2, 2)); // nada excavado alrededor
        await rig.Dispatch();
        Assert.Equal((2, 2), Where(rig.Held[worker]));

        await rig.Send(worker, "WorkerStopped", new WorkerStoppedBody("x"), rig.Held[worker]);
        rig.Held.Clear();
        await rig.Dispatch();
        Assert.Equal(((2, 2), 2), (Where(rig.Held[worker]), rig.Held[worker].Generation));
    }

    [Fact]
    public async Task NewProject_DoesNotInheritWhereTheWorkerWas()
    {
        await using var rig = await Rig.Create(cluster, 1, Rig.Grid(5, 1));
        var worker = rig.Workers[0];
        await rig.Finish();
        var next = await rig.Engine.CreateProject(Rig.Grid(5, 1));
        await rig.Engine.ChangeStatus(next, "start");
        var notice = Assert.Single(await rig.Dispatch());
        // Terminó en el piso 0 del anterior; en este está arriba y va al más cercano, sin restricciones.
        Assert.Equal(0, ((TaskAssignedBody)notice.Body).Layer);
    }
}
