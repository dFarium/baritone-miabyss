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

var app = await OrchestratorApp.Build(new OrchestratorOptions
{
    ConnectionString = connectionString,
    Port = port,
    DashboardPath = Environment.GetEnvironmentVariable("ORCHESTRATOR_DASHBOARD") ?? FindDashboard(),
});
await app.RunAsync();
return 0;

// Sin configurar, se busca dashboard/dist subiendo desde donde está el programa.
static string? FindDashboard()
{
    for (var folder = new DirectoryInfo(AppContext.BaseDirectory); folder is not null; folder = folder.Parent)
    {
        var candidate = Path.Combine(folder.FullName, "dashboard", "dist");
        if (File.Exists(Path.Combine(candidate, "index.html"))) return candidate;
    }
    return null;
}
