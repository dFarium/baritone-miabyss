using Npgsql;

namespace Orchestrator.Db;

/// <summary>Una transacción abierta y las consultas que se hacen dentro de ella.</summary>
public sealed class Tx(NpgsqlConnection connection, NpgsqlTransaction transaction)
{
    private NpgsqlCommand Command(string sql, (string Name, object? Value)[] args)
    {
        var command = new NpgsqlCommand(sql, connection, transaction);
        foreach (var (name, value) in args)
            command.Parameters.AddWithValue(name, value ?? DBNull.Value);
        return command;
    }

    public async Task<int> Exec(string sql, params (string, object?)[] args)
    {
        await using var command = Command(sql, args);
        return await command.ExecuteNonQueryAsync();
    }

    public async Task<List<T>> Query<T>(string sql, Func<NpgsqlDataReader, T> map, params (string, object?)[] args)
    {
        await using var command = Command(sql, args);
        await using var reader = await command.ExecuteReaderAsync();
        var rows = new List<T>();
        while (await reader.ReadAsync())
            rows.Add(map(reader));
        return rows;
    }

    public async Task<T?> One<T>(string sql, Func<NpgsqlDataReader, T> map, params (string, object?)[] args) where T : class =>
        (await Query(sql, map, args)).FirstOrDefault();

    public async Task<long?> Scalar(string sql, params (string, object?)[] args)
    {
        await using var command = Command(sql, args);
        var value = await command.ExecuteScalarAsync();
        return value is null or DBNull ? null : Convert.ToInt64(value);
    }
}

public static class Database
{
    public static async Task<T> InTransaction<T>(this NpgsqlDataSource source, Func<Tx, Task<T>> work)
    {
        await using var connection = await source.OpenConnectionAsync();
        await using var transaction = await connection.BeginTransactionAsync();
        var result = await work(new Tx(connection, transaction));
        await transaction.CommitAsync();
        return result;
    }

    /// <summary>Aplica en orden los archivos SQL incrustados que falten. Se puede llamar las veces que haga falta.</summary>
    public static async Task<int> Migrate(this NpgsqlDataSource source)
    {
        var assembly = typeof(Database).Assembly;
        var files = assembly.GetManifestResourceNames().Where(n => n.EndsWith(".sql")).Order(StringComparer.Ordinal).ToList();
        return await source.InTransaction(async tx =>
        {
            // Dos orquestadores arrancando a la vez no deben crear las tablas dos veces.
            await tx.Exec("SELECT pg_advisory_xact_lock(727274)");
            await tx.Exec("CREATE TABLE IF NOT EXISTS schema_migrations (name text PRIMARY KEY, applied_at timestamptz NOT NULL DEFAULT now())");
            var applied = (await tx.Query("SELECT name FROM schema_migrations", r => r.GetString(0))).ToHashSet();
            var count = 0;
            foreach (var file in files.Where(f => !applied.Contains(f)))
            {
                using var reader = new StreamReader(assembly.GetManifestResourceStream(file)!);
                await tx.Exec(await reader.ReadToEndAsync());
                await tx.Exec("INSERT INTO schema_migrations (name) VALUES (@name)", ("name", file));
                count++;
            }
            return count;
        });
    }
}
