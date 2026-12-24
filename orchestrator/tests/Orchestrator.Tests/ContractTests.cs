using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.Json.Serialization;

namespace Orchestrator.Tests;

public class ContractTests
{
    private static readonly Dictionary<string, Type> Bodies = new()
    {
        ["WorkerRegistered"] = typeof(WorkerRegisteredBody),
        ["Heartbeat"] = typeof(HeartbeatBody),
        ["TaskAcknowledged"] = typeof(TaskAcknowledgedBody),
        ["TaskProgress"] = typeof(TaskProgressBody),
        ["TaskCompleted"] = typeof(TaskCompletedBody),
        ["WorkerStateChanged"] = typeof(WorkerStateChangedBody),
        ["DepositMade"] = typeof(DepositMadeBody),
        ["WorkerStopped"] = typeof(WorkerStoppedBody),
        ["CommandAcknowledged"] = typeof(CommandAcknowledgedBody),
        ["Welcome"] = typeof(WelcomeBody),
        ["Ack"] = typeof(AckBody),
        ["TaskAssigned"] = typeof(TaskAssignedBody),
        ["CommandIssued"] = typeof(CommandIssuedBody),
        ["ConfigurationChanged"] = typeof(ProjectConfig),
    };

    private static readonly JsonSerializerOptions Strict = new(Protocol.Json)
    {
        UnmappedMemberHandling = JsonUnmappedMemberHandling.Disallow,
    };

    private static string Folder => Path.Combine(AppContext.BaseDirectory, "contracts");

    [Fact]
    public void EveryMessageHasAnExampleThatRoundTrips()
    {
        var seen = new HashSet<string>();
        foreach (var file in Directory.GetFiles(Folder, "*.json"))
        {
            var text = File.ReadAllText(file);
            var envelope = JsonSerializer.Deserialize<Envelope>(text, Strict)!;
            Assert.Equal(Protocol.Version, envelope.V);
            Assert.StartsWith(envelope.Type + ".", Path.GetFileName(file));
            seen.Add(envelope.Type);

            var type = Bodies[envelope.Type];
            var body = envelope.Body.Deserialize(type, Strict)!;
            var rewritten = envelope with { Body = JsonSerializer.SerializeToElement(body, type, Protocol.Json) };
            Assert.True(JsonNode.DeepEquals(JsonNode.Parse(text), JsonSerializer.SerializeToNode(rewritten, Protocol.Json)),
                $"{Path.GetFileName(file)} no sobrevive a leer y escribir");
        }
        Assert.Equal(Bodies.Keys.Order(), seen.Order());
    }
}
