using Orchestrator;

var connectionString = Environment.GetEnvironmentVariable("ORCHESTRATOR_DB");
if (string.IsNullOrWhiteSpace(connectionString))
{
    Console.Error.WriteLine("Falta la variable de entorno ORCHESTRATOR_DB con la cadena de conexión a PostgreSQL " +
                            "(Host=...;Port=...;Database=...;Username=...;Password=...).");
    return 1;
}

var portText = Environment.GetEnvironmentVariable("ORCHESTRATOR_PORT");
var port = 5280;
if (portText is not null && !(int.TryParse(portText, out port) && port is > 0 and < 65536))
{
    Console.Error.WriteLine("ORCHESTRATOR_PORT no es un puerto válido.");
    return 1;
}

var app = await OrchestratorApp.Build(new OrchestratorOptions { ConnectionString = connectionString, Port = port });
await app.RunAsync();
return 0;
