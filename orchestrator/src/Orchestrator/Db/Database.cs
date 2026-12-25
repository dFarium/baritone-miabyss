using Microsoft.EntityFrameworkCore;
using Npgsql;

namespace Orchestrator.Db;

public static class Database
{
    /// <summary>Una operación: un contexto propio y una transacción. Sin reintentos.</summary>
    public static async Task<T> InTransaction<T>(this IDbContextFactory<OrchestratorContext> factory,
        Func<OrchestratorContext, Task<T>> work)
    {
        await using var db = await factory.CreateDbContextAsync();
        await using var transaction = await db.Database.BeginTransactionAsync();
        var result = await work(db);
        await transaction.CommitAsync();
        return result;
    }

    /// <summary>
    /// Aplica las migraciones que falten; se puede llamar las veces que haga falta. EF toma un bloqueo en la base
    /// mientras migra, así que dos orquestadores que arrancan a la vez no crean las tablas dos veces.
    /// </summary>
    public static async Task Migrate(this NpgsqlDataSource source)
    {
        // Migrate() de EF crearía la base si no existe: un nombre mal escrito tiene que seguir dando error.
        await using (await source.OpenConnectionAsync())
        {
        }
        // La tabla de historial va en el esquema activo; sin decirlo, EF la buscaría en public.
        var schema = new NpgsqlConnectionStringBuilder(source.ConnectionString).SearchPath?.Split(',')[0].Trim();
        for (var attempt = 1; ; attempt++)
        {
            await using var db = new OrchestratorContext(OrchestratorContext.Options(source, schema));
            try
            {
                await db.Database.MigrateAsync();
                return;
            }
            // El bloqueo de EF se suelta entre una migración y la siguiente: con dos arrancando a la vez, una puede
            // encontrarse hecho lo que iba a hacer. Se repite y ya lo ve aplicado.
            catch (PostgresException e) when (attempt < 5 && e.SqlState is PostgresErrorCodes.DuplicateColumn
                or PostgresErrorCodes.DuplicateTable or PostgresErrorCodes.DuplicateObject or PostgresErrorCodes.UniqueViolation)
            {
            }
        }
    }
}
