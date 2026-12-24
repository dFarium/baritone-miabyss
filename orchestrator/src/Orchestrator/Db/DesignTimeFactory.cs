using Microsoft.EntityFrameworkCore.Design;
using Npgsql;

namespace Orchestrator.Db;

/// <summary>Solo para generar migraciones con dotnet-ef: no se conecta a nada ni arranca el servicio.</summary>
public sealed class DesignTimeFactory : IDesignTimeDbContextFactory<OrchestratorContext>
{
    public OrchestratorContext CreateDbContext(string[] args) =>
        new(OrchestratorContext.Options(NpgsqlDataSource.Create("Host=127.0.0.1;Database=orchestrator")));
}
