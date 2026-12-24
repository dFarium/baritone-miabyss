using System.Collections.Concurrent;
using System.Diagnostics;
using System.Reflection;
using System.Text.RegularExpressions;
using Npgsql;
using Orchestrator.Tests;
using Xunit.v3;

[assembly: RecordEvidence]

namespace Orchestrator.Tests;

/// <summary>
/// Deja las pruebas guardadas en un PostgreSQL permanente (ORCHESTRATOR_EVIDENCE_DB): una sola base, un esquema
/// por prueba que nunca se borra y dos tablas de resumen en public. No toca nada que no sea de esta corrida.
/// </summary>
public sealed partial class Evidence
{
    public const string Variable = "ORCHESTRATOR_EVIDENCE_DB";
    private const string DatabaseName = "mining_orchestrator_pruebas";
    private const int MaxIdentifier = 63;

    private readonly NpgsqlConnectionStringBuilder server;
    private readonly ConcurrentDictionary<string, List<string>> schemas = new();
    private readonly ConcurrentDictionary<string, long> cases = new();
    private readonly HashSet<string> names = [];
    private long run;
    private string stamp = "";

    public static Evidence? Current { get; private set; }

    private Evidence(NpgsqlConnectionStringBuilder server) => this.server = server;

    public static Evidence? Start()
    {
        var text = Environment.GetEnvironmentVariable(Variable);
        if (string.IsNullOrWhiteSpace(text)) return null;
        NpgsqlConnectionStringBuilder server;
        try
        {
            server = new NpgsqlConnectionStringBuilder(text);
        }
        catch (ArgumentException)
        {
            // Sin el detalle: podría repetir parte de la clave.
            throw new InvalidOperationException($"{Variable} no es una cadena de conexión válida");
        }

        var evidence = new Evidence(server);
        evidence.Open();
        return Current = evidence;
    }

    private void Open()
    {
        using (var admin = Connect("postgres"))
        {
            if (Scalar(admin, "SELECT 1 FROM pg_database WHERE datname = @n", ("n", DatabaseName)) is null)
                try { Scalar(admin, $"CREATE DATABASE {DatabaseName}"); }
                catch (PostgresException e) when (e.SqlState is PostgresErrorCodes.DuplicateDatabase or PostgresErrorCodes.UniqueViolation) { }
        }

        using var connection = Connect(DatabaseName);
        Scalar(connection,
            """
            SELECT pg_advisory_lock(727275);
            CREATE TABLE IF NOT EXISTS public.corridas (
                id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                inicio timestamptz NOT NULL DEFAULT now(),
                fin timestamptz,
                version_postgres text NOT NULL,
                commit_git text,
                cambios_sin_guardar boolean,
                total int, pasaron int, fallaron int, omitidas int);
            CREATE TABLE IF NOT EXISTS public.casos (
                id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                corrida_id bigint NOT NULL REFERENCES public.corridas,
                nombre text NOT NULL,
                resultado text NOT NULL CHECK (resultado IN ('en_curso','paso','fallo','omitida')),
                duracion_ms double precision,
                esquema text,
                error text);
            SELECT pg_advisory_unlock(727275);
            """);
        var changes = Git("status", "--porcelain");
        run = (long)Scalar(connection,
            """
            INSERT INTO public.corridas (version_postgres, commit_git, cambios_sin_guardar)
            VALUES (current_setting('server_version'), @c, @d) RETURNING id
            """,
            ("c", Git("rev-parse", "HEAD")), ("d", changes is null ? null : changes.Length > 0))!;
        stamp = DateTime.Now.ToString("yyyyMMdd_HHmmss");
    }

    /// <summary>Crea un esquema para la prueba en curso y devuelve la conexión que trabaja dentro de él.</summary>
    public string NewSchema()
    {
        var test = TestContext.Current.Test ?? throw new InvalidOperationException("solo desde una prueba");
        var schema = Reserve(ShortName(test.TestDisplayName));
        using (var connection = Connect(DatabaseName))
            Scalar(connection, $"CREATE SCHEMA {schema}"); // sin IF NOT EXISTS: nunca se reutiliza uno
        schemas.GetOrAdd(test.UniqueID, _ => []).Add(schema);
        return new NpgsqlConnectionStringBuilder(server.ConnectionString)
        {
            Database = DatabaseName,
            SearchPath = schema,
            Pooling = true,
            MaxPoolSize = 15, // para no agotar las conexiones de un servidor con los valores de fábrica
        }.ConnectionString;
    }

    private string Reserve(string test)
    {
        // Del nombre interesa el método, sin la clase.
        var arguments = test.IndexOf('(');
        var method = test[(test.LastIndexOf('.', arguments < 0 ? test.Length - 1 : arguments) + 1)..];
        var wanted = NotAllowed().Replace($"c{run}_{stamp}_{method}".ToLowerInvariant(), "_").TrimEnd('_');
        lock (names)
        {
            for (var n = 1; ; n++)
            {
                var suffix = n == 1 ? "" : $"_{n}";
                var name = wanted[..Math.Min(wanted.Length, MaxIdentifier - suffix.Length)] + suffix;
                if (names.Add(name)) return name;
            }
        }
    }

    public static string ShortName(string displayName) =>
        displayName.StartsWith("Orchestrator.Tests.", StringComparison.Ordinal) ? displayName["Orchestrator.Tests.".Length..] : displayName;

    public void Begin(string testId, string name)
    {
        using var connection = Connect(DatabaseName);
        cases[testId] = (long)Scalar(connection,
            "INSERT INTO public.casos (corrida_id, nombre, resultado) VALUES (@r, @n, 'en_curso') RETURNING id",
            ("r", run), ("n", ShortName(name)))!;
    }

    public void End(string testId, string result, double milliseconds, string? error)
    {
        if (server.Password is { Length: > 0 } password) error = error?.Replace(password, "***");
        using var connection = Connect(DatabaseName);
        Scalar(connection, "UPDATE public.casos SET resultado = @res, duracion_ms = @ms, esquema = @s, error = @e WHERE id = @id",
            ("res", result), ("ms", milliseconds),
            ("s", schemas.TryGetValue(testId, out var own) ? string.Join(", ", own) : null),
            ("e", error), ("id", cases[testId]));
    }

    /// <summary>Cierra la corrida. Si se canceló o quedó algún caso a medias, se queda sin fin: está incompleta.</summary>
    public void Finish(bool cancelled)
    {
        Current = null;
        if (cancelled) return;
        using var connection = Connect(DatabaseName);
        Scalar(connection,
            """
            UPDATE public.corridas SET fin = now(), total = t.total, pasaron = t.paso, fallaron = t.fallo, omitidas = t.omitida
            FROM (SELECT count(*) total,
                         count(*) FILTER (WHERE resultado = 'paso') paso,
                         count(*) FILTER (WHERE resultado = 'fallo') fallo,
                         count(*) FILTER (WHERE resultado = 'omitida') omitida
                  FROM public.casos WHERE corrida_id = @r) t
            WHERE id = @r AND NOT EXISTS (SELECT 1 FROM public.casos WHERE corrida_id = @r AND resultado = 'en_curso')
            """, ("r", run));
    }

    private NpgsqlConnection Connect(string database)
    {
        var connection = new NpgsqlConnection(new NpgsqlConnectionStringBuilder(server.ConnectionString)
        {
            Database = database,
            SearchPath = null,
            Pooling = false,
        }.ConnectionString);
        connection.Open();
        return connection;
    }

    private static object? Scalar(NpgsqlConnection connection, string sql, params (string Name, object? Value)[] args)
    {
        using var command = new NpgsqlCommand(sql, connection);
        foreach (var (name, value) in args)
            command.Parameters.AddWithValue(name, value ?? DBNull.Value);
        return command.ExecuteScalar();
    }

    private static string? Git(params string[] arguments)
    {
        var info = new ProcessStartInfo("git") { RedirectStandardOutput = true, RedirectStandardError = true };
        info.ArgumentList.Add("-C");
        info.ArgumentList.Add(AppContext.BaseDirectory);
        foreach (var argument in arguments) info.ArgumentList.Add(argument);
        try
        {
            using var process = Process.Start(info)!;
            process.ErrorDataReceived += (_, _) => { };
            process.BeginErrorReadLine();
            var output = process.StandardOutput.ReadToEnd().Trim();
            process.WaitForExit();
            return process.ExitCode == 0 ? output : null;
        }
        catch (System.ComponentModel.Win32Exception)
        {
            return null; // sin git instalado
        }
    }

    [GeneratedRegex("[^a-z0-9]+")]
    private static partial Regex NotAllowed();
}

/// <summary>Anota cada caso de la suite, use o no base de datos.</summary>
public sealed class RecordEvidenceAttribute : BeforeAfterTestAttribute
{
    public override void Before(MethodInfo methodUnderTest, IXunitTest test) =>
        Evidence.Current?.Begin(test.UniqueID, test.TestDisplayName);

    public override void After(MethodInfo methodUnderTest, IXunitTest test)
    {
        if (Evidence.Current is not { } evidence) return;
        var state = TestContext.Current.TestState
                    ?? throw new InvalidOperationException("xunit no dio el resultado del caso");
        var result = state.Result switch
        {
            TestResult.Passed => "paso",
            TestResult.Failed => "fallo",
            _ => "omitida",
        };
        var error = state.Result == TestResult.Failed
            ? string.Join(Environment.NewLine, (state.ExceptionTypes ?? []).Zip(state.ExceptionMessages ?? [], (t, m) => $"{t}: {m}"))
            : null;
        evidence.End(test.UniqueID, result, (double)(state.ExecutionTime ?? 0), error); // ya viene en milisegundos
    }
}
