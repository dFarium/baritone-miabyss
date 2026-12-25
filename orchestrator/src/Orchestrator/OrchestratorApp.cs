using System.Net;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Infrastructure;
using Microsoft.Extensions.FileProviders;
using Npgsql;
using Orchestrator.Db;

namespace Orchestrator;

public static class OrchestratorApp
{
    /// <summary>Aplica las migraciones y deja el servicio listo para arrancar.</summary>
    public static async Task<WebApplication> Build(OrchestratorOptions options, TimeProvider? time = null,
        LogLevel logLevel = LogLevel.Information)
    {
        var builder = WebApplication.CreateSlimBuilder();
        builder.Logging.SetMinimumLevel(logLevel);
        builder.Logging.AddFilter("Microsoft.AspNetCore", LogLevel.Warning);
        // Solo en 127.0.0.1: se descarta cualquier dirección que llegue por configuración.
        builder.WebHost.ConfigureKestrel(kestrel =>
        {
            kestrel.Configure(new ConfigurationBuilder().Build());
            kestrel.Listen(IPAddress.Loopback, options.Port);
        });
        builder.WebHost.UseUrls();
        builder.Services.AddSingleton(options);
        builder.Services.AddSingleton(time ?? TimeProvider.System);
        builder.Services.AddSingleton(_ => NpgsqlDataSource.Create(options.ConnectionString));
        builder.Services.AddSingleton<IDbContextFactory<OrchestratorContext>>(services =>
            new PooledDbContextFactory<OrchestratorContext>(
                OrchestratorContext.Options(services.GetRequiredService<NpgsqlDataSource>())));
        builder.Services.AddSingleton<Engine>();
        builder.Services.AddSingleton<WorkerHub>();
        builder.Services.AddHostedService<Sweeper>();
        builder.Services.AddSignalR(o => o.KeepAliveInterval = TimeSpan.FromSeconds(3));
        builder.Services.AddSingleton<DashboardBroadcaster>();
        builder.Services.AddHostedService(services => services.GetRequiredService<DashboardBroadcaster>());
        builder.Services.ConfigureHttpJsonOptions(o =>
        {
            o.SerializerOptions.RespectRequiredConstructorParameters = true;
            o.SerializerOptions.RespectNullableAnnotations = true;
        });
        builder.Services.Configure<RouteHandlerOptions>(o => o.ThrowOnBadRequest = true);

        var app = builder.Build();
        await app.Services.GetRequiredService<NpgsqlDataSource>().Migrate();
        await app.Services.GetRequiredService<Engine>().HoldIfInterrupted();

        // Una página abierta en el navegador también llega a 127.0.0.1: se la distingue por el Origin, y el Host
        // descarta los nombres ajenos que resuelven a esta máquina.
        app.Use(async (context, next) =>
        {
            var host = context.Request.Host.Host;
            var origin = context.Request.Headers.Origin;
            if (host != "127.0.0.1" && !string.Equals(host, "localhost", StringComparison.OrdinalIgnoreCase))
                await Reject(context, 400, "host no admitido");
            else if (origin.Count > 0 && !IsOwnOrigin(context, origin.ToString()) &&
                     !options.AllowedOrigins.Contains(origin.ToString()))
                await Reject(context, 403, "origen no admitido");
            else
                await next(context);
        });

        app.Use(async (context, next) =>
        {
            try
            {
                await next(context);
            }
            catch (ApiException e)
            {
                context.Response.StatusCode = e.Status;
                await context.Response.WriteAsJsonAsync(new ErrorResponse(e.Errors));
            }
            catch (BadHttpRequestException e)
            {
                context.Response.StatusCode = e.StatusCode;
                await context.Response.WriteAsJsonAsync(new ErrorResponse(["cuerpo inválido o incompleto"]));
            }
        });
        app.UseWebSockets(new WebSocketOptions { KeepAliveInterval = TimeSpan.FromSeconds(10) });
        Map(app);
        MapDashboard(app, options.DashboardPath);
        return app;
    }

    /// <summary>La página que sirve este mismo servicio: mismo nombre que el Host y el puerto en el que se escucha.</summary>
    private static bool IsOwnOrigin(HttpContext context, string origin) =>
        context.Request.Host.Port == context.Connection.LocalPort &&
        string.Equals(origin, $"http://{context.Request.Host.Value}", StringComparison.OrdinalIgnoreCase);

    private static void MapDashboard(WebApplication app, string? path)
    {
        app.MapHub<DashboardHub>("/hub/dashboard");
        if (path is not null && File.Exists(Path.Combine(path, "index.html")))
        {
            var files = new PhysicalFileProvider(Path.GetFullPath(path));
            app.UseDefaultFiles(new DefaultFilesOptions { FileProvider = files });
            app.UseStaticFiles(new StaticFileOptions { FileProvider = files });
        }
        else
            app.MapGet("/", () => Results.Text(
                "El dashboard no está compilado. En la carpeta dashboard/ del repositorio: npm ci && npm run build. " +
                "Después, reinicia el orquestador. La API funciona igualmente.", "text/plain; charset=utf-8"));
    }

    private static Task Reject(HttpContext context, int status, string error)
    {
        context.Response.StatusCode = status;
        return context.Response.WriteAsJsonAsync(new ErrorResponse([error]));
    }

    private static void Map(WebApplication app)
    {
        app.Map("/ws/worker", (HttpContext context, WorkerHub hub) => hub.Serve(context));

        app.MapPost("/projects", async (CreateProjectRequest request, Engine engine) =>
        {
            var id = await engine.CreateProject(request);
            return Results.Created($"/projects/{id}", await engine.GetProject(id));
        });
        app.MapGet("/projects", (Engine engine) => engine.ListProjects());
        app.MapGet("/projects/{id:long}", (long id, Engine engine) => engine.GetProject(id));
        foreach (var action in new[] { "start", "pause", "resume", "stop" })
            app.MapPost($"/projects/{{id:long}}/{action}", async (long id, Engine engine, WorkerHub hub) =>
            {
                await hub.Send(await engine.ChangeStatus(id, action));
                await hub.Dispatch();
                return await engine.GetProject(id);
            });
        app.MapPut("/projects/{id:long}/config", async (long id, UpdateConfigRequest request, Engine engine, WorkerHub hub) =>
        {
            var (config, notices) = await engine.UpdateConfig(id, request);
            await hub.Send(notices);
            await hub.Dispatch();
            return config;
        });

        app.MapGet("/servers", (Engine engine) => engine.ListServers());
        app.MapPost("/servers", async (ServerRequest request, Engine engine) =>
            Results.Json(await engine.AddServer(request.Address), statusCode: 201));
        app.MapDelete("/servers/{address}", (string address, Engine engine) => engine.RemoveServer(address));

        app.MapPost("/workers", async (CreateWorkerRequest request, Engine engine) =>
            Results.Json(await engine.CreateWorker(request.Name), statusCode: 201));
        app.MapGet("/workers", (Engine engine, WorkerHub hub) => engine.ListWorkers(hub.Connected));
        app.MapPost("/workers/{id:long}/reactivate", async (long id, Engine engine, WorkerHub hub) =>
        {
            await hub.Send(await engine.Reactivate(id));
            await hub.Dispatch();
            return await engine.ListWorkers(hub.Connected);
        });
    }
}
