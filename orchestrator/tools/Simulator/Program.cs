using System.Globalization;
using System.Net.Http.Json;
using Orchestrator;
using Simulator;

var count = 8;
var port = 5280;
var speed = 1.0;
var faults = new Faults();

foreach (var argument in args)
{
    var parts = argument.Split('=', 2);
    var value = parts.Length == 2 ? parts[1] : "";
    var ok = parts[0] switch
    {
        "--workers" => int.TryParse(value, out count) && count is > 0 and <= 64,
        "--puerto" => int.TryParse(value, out port) && port is > 0 and < 65536,
        "--velocidad" => double.TryParse(value, CultureInfo.InvariantCulture, out speed) && speed is > 0 and <= 1000,
        "--repasos-con-bloques" => int.TryParse(value, out var reworks) && (faults.PendingReworks = reworks) >= 0,
        _ => false,
    };
    if (!ok)
    {
        Console.Error.WriteLine("Uso: Simulator [--workers=8] [--puerto=5280] [--velocidad=1] [--repasos-con-bloques=0]");
        return 1;
    }
}

// La dirección no se puede cambiar: el simulador solo habla con un orquestador de esta máquina.
var http = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{port}") };
var socket = new Uri($"ws://127.0.0.1:{port}/ws/worker");
var run = Guid.NewGuid().ToString("N")[..4];
var workers = new List<SimulatedWorker>();
try
{
    for (var i = 1; i <= count; i++)
    {
        var response = await http.PostAsJsonAsync("/workers", new CreateWorkerRequest($"sim-{run}-{i}"));
        response.EnsureSuccessStatusCode();
        var created = (await response.Content.ReadFromJsonAsync<CreatedWorker>())!;
        workers.Add(new SimulatedWorker(i, created.Name, created.Token, socket, speed, faults));
    }
}
catch (HttpRequestException e)
{
    Console.Error.WriteLine($"No se pudo dar de alta a los workers en 127.0.0.1:{port}: {e.Message}");
    return 1;
}

using var stop = new CancellationTokenSource();
Console.CancelKeyPress += (_, e) =>
{
    e.Cancel = true;
    stop.Cancel();
};
var running = workers.Select(w => w.Run(stop.Token)).ToList();
Console.WriteLine($"{count} workers simulados (sim-{run}-1 a {count}). Órdenes: desconectar N, conectar N, repaso, salir.");

var console = Task.Run(() =>
{
    while (Console.ReadLine() is { } line)
    {
        var words = line.Split(' ', StringSplitOptions.RemoveEmptyEntries);
        var worker = words.Length == 2 && int.TryParse(words[1], out var n) ? workers.FirstOrDefault(w => w.Number == n) : null;
        switch (words.FirstOrDefault())
        {
            case "desconectar" when worker is not null:
                worker.Unplugged = true;
                Console.WriteLine($"{worker.Name} desconectado");
                break;
            case "conectar" when worker is not null:
                worker.Unplugged = false;
                Console.WriteLine($"{worker.Name} conectando");
                break;
            case "repaso":
                faults.PendingReworks++;
                Console.WriteLine("el próximo repaso encontrará bloques");
                break;
            case "salir":
                stop.Cancel();
                return;
            default:
                Console.WriteLine("órdenes: desconectar N, conectar N, repaso, salir");
                break;
        }
    }
});

await Task.WhenAll(running);
return 0;
