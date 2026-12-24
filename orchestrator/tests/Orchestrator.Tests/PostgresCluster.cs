using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using Npgsql;
using Orchestrator.Tests;

[assembly: AssemblyFixture(typeof(PostgresCluster))]

namespace Orchestrator.Tests;

/// <summary>
/// PostgreSQL temporal y propio, solo en 127.0.0.1 y con los datos fuera del repositorio.
/// Se crea una vez para toda la suite y se borra al terminar.
/// Con ORCHESTRATOR_EVIDENCE_DB se usa en su lugar ese servidor y lo escrito se conserva: ver <see cref="Evidence"/>.
/// </summary>
public sealed class PostgresCluster : IAsyncLifetime
{
    private static readonly string Bin =
        Environment.GetEnvironmentVariable("ORCHESTRATOR_TEST_PGBIN") ?? @"C:\Program Files\PostgreSQL\19\bin";

    private readonly string password = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
    private string directory = "";
    private int port;
    private int databases;
    private bool running;
    private Evidence? evidence;

    private string Data => Path.Combine(directory, "data");

    public async ValueTask InitializeAsync()
    {
        evidence = Evidence.Start();
        if (evidence is not null) return;
        directory = Directory.CreateTempSubdirectory("orch-pg-").FullName;
        AppDomain.CurrentDomain.ProcessExit += (_, _) => Stop();
        try
        {
            var passwordFile = Path.Combine(directory, "pw");
            await File.WriteAllTextAsync(passwordFile, password);
            Run("initdb", "-D", Data, "-U", "postgres", "-A", "scram-sha-256", $"--pwfile={passwordFile}",
                "-E", "UTF8", "--locale=C", "--no-sync");
            File.Delete(passwordFile);

            using (var listener = new TcpListener(IPAddress.Loopback, 0))
            {
                listener.Start();
                port = ((IPEndPoint)listener.LocalEndpoint).Port;
            }
            running = true;
            Run("pg_ctl", "start", "-D", Data, "-w", "-l", Path.Combine(directory, "server.log"),
                "-o", $"-p {port} -h 127.0.0.1 -c fsync=off -c max_connections=200");
        }
        catch
        {
            Stop();
            throw;
        }
    }

    public ValueTask DisposeAsync()
    {
        evidence?.Finish(TestContext.Current.CancellationToken.IsCancellationRequested);
        Stop();
        return ValueTask.CompletedTask;
    }

    /// <summary>Crea una base vacía (o un esquema, con evidencia) para una prueba y devuelve su cadena de conexión.</summary>
    public async Task<string> NewDatabase()
    {
        if (evidence is not null) return evidence.NewSchema();
        var name = $"test_{Interlocked.Increment(ref databases)}";
        await using var connection = new NpgsqlConnection(ConnectionString("postgres", pooling: false));
        await connection.OpenAsync();
        await using var command = new NpgsqlCommand($"CREATE DATABASE {name}", connection);
        await command.ExecuteNonQueryAsync();
        return ConnectionString(name, pooling: true);
    }

    private string ConnectionString(string database, bool pooling) =>
        $"Host=127.0.0.1;Port={port};Database={database};Username=postgres;Password={password};Pooling={pooling};Maximum Pool Size=30";

    private void Stop()
    {
        if (directory == "") return;
        if (running)
        {
            try { Run("pg_ctl", "stop", "-D", Data, "-m", "immediate", "-w"); }
            catch (InvalidOperationException) { /* no llegó a arrancar */ }
            running = false;
        }
        for (var attempt = 0; attempt < 20 && Directory.Exists(directory); attempt++)
        {
            try { Directory.Delete(directory, recursive: true); }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Thread.Sleep(100); }
        }
        if (!Directory.Exists(directory)) directory = "";
    }

    private static void Run(string program, params string[] arguments)
    {
        // Sin leer las salidas hasta el final: el servidor que arranca pg_ctl las hereda y no las cierra.
        var info = new ProcessStartInfo(Path.Combine(Bin, program))
        {
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            RedirectStandardInput = true,
        };
        foreach (var argument in arguments) info.ArgumentList.Add(argument);
        using var process = Process.Start(info)!;
        process.OutputDataReceived += (_, _) => { };
        process.ErrorDataReceived += (_, _) => { };
        process.BeginOutputReadLine();
        process.BeginErrorReadLine();
        if (!SpinWait.SpinUntil(() => process.HasExited, TimeSpan.FromSeconds(60)))
        {
            process.Kill(entireProcessTree: true);
            throw new InvalidOperationException($"{program} no terminó a tiempo");
        }
        if (process.ExitCode != 0)
            throw new InvalidOperationException($"{program} salió con código {process.ExitCode}");
    }
}
