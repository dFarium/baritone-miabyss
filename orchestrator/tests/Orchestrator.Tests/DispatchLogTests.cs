using System.Text.Json;

namespace Orchestrator.Tests;

/// <summary>El registro de cada vuelta de reparto (docs/20-grabacion.md).</summary>
public class DispatchLogTests(PostgresCluster cluster)
{
    private static async Task<List<JsonElement>> Rows(Rig rig)
    {
        await using var command = rig.Db.CreateCommand("SELECT body::text FROM dispatch_log ORDER BY id");
        await using var reader = await command.ExecuteReaderAsync(TestContext.Current.CancellationToken);
        var rows = new List<JsonElement>();
        while (await reader.ReadAsync(TestContext.Current.CancellationToken))
            rows.Add(JsonDocument.Parse(reader.GetString(0)).RootElement);
        return rows;
    }

    private static long[] Score(JsonElement candidate) => [.. candidate.GetProperty("s").EnumerateArray().Select(v => v.GetInt64())];

    [Fact]
    public async Task Chosen_IsTheLowestScoreLeft_AndWhoWaitsHasAReason()
    {
        await using var rig = await Rig.Create(cluster, 3, Rig.Grid(7, 1));
        var (left, right, digger) = (rig.Workers[0], rig.Workers[1], rig.Workers[2]);
        await rig.Place(left, (0, 0), (0, 0));
        await rig.Place(right, (6, 0), (6, 0));
        await rig.Place(digger, (6, 0));
        await rig.Dispatch(left, right);
        await rig.Dispatch();

        var decisions = (await Rows(rig)).SelectMany(r => r.GetProperty("decisiones").EnumerateArray()).ToList();
        Assert.NotEmpty(decisions);
        foreach (var decision in decisions)
        {
            var candidates = decision.GetProperty("cand").EnumerateArray().ToList();
            Assert.Equal(7, candidates.Count);
            var chosen = decision.GetProperty("a");
            if (chosen.ValueKind == JsonValueKind.Null)
            {
                Assert.False(string.IsNullOrEmpty(decision.GetProperty("motivo").GetString()));
                continue;
            }
            var elected = candidates[chosen.GetInt32()];
            Assert.False(elected.TryGetProperty("x", out _));
            foreach (var other in candidates.Where(c => !c.TryGetProperty("x", out _)))
                Assert.True(Score(elected).AsSpan().SequenceCompareTo(Score(other)) <= 0);
        }
        // El de la derecha no llega a lo que queda, y queda dicho por qué.
        var waiting = decisions.Last(d => d.GetProperty("worker").GetInt64() == right);
        Assert.Equal(JsonValueKind.Null, waiting.GetProperty("a").ValueKind);
        Assert.Contains(waiting.GetProperty("cand").EnumerateArray(),
            c => c.TryGetProperty("x", out var x) && x.GetString() == "inalcanzable");
    }

    [Fact]
    public async Task SameSituation_AddsNoRow_AndAClosedAssignmentDoes()
    {
        await using var rig = await Rig.Create(cluster, 2, Rig.Grid(1, 1));
        await rig.Dispatch();
        await rig.Dispatch();
        var settled = (await Rows(rig)).Count;
        await rig.Dispatch();
        await rig.Dispatch();
        Assert.Equal(settled, (await Rows(rig)).Count);

        await rig.CompleteAll();
        await rig.Dispatch();
        var rows = await Rows(rig);
        Assert.True(rows.Count > settled);
        var closed = rows.SelectMany(r => r.GetProperty("cerradas").EnumerateArray()).ToList();
        Assert.Equal("completed", Assert.Single(closed).GetProperty("fin").GetString());
        Assert.Equal(Enumerable.Range(0, rows.Count).Select(t => (long)t), rows.Select(r => r.GetProperty("t").GetInt64()));
    }

    [Fact]
    public async Task BrokenLog_DoesNotStopTheDispatch()
    {
        await using var rig = await Rig.Create(cluster, 1, Rig.Grid(1, 1));
        await rig.Execute("DROP TABLE dispatch_log");
        Assert.Single(await rig.Dispatch());
    }
}
