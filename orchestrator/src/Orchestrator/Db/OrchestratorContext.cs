using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Metadata.Conventions;
using Npgsql;

namespace Orchestrator.Db;

/// <summary>
/// El esquema entero. Los nombres de tablas, columnas, claves, restricciones e índices se fijan a mano.
/// Las consultas no hacen seguimiento: se escribe con SaveChanges al insertar y con ExecuteUpdate al cambiar.
/// </summary>
public sealed class OrchestratorContext(DbContextOptions<OrchestratorContext> options) : DbContext(options)
{
    public const string HistoryTable = "schema_migrations";

    public DbSet<Project> Projects => Set<Project>();
    public DbSet<Layer> Layers => Set<Layer>();
    public DbSet<Sector> Sectors => Set<Sector>();
    public DbSet<Worker> Workers => Set<Worker>();
    public DbSet<WorkerSession> WorkerSessions => Set<WorkerSession>();
    public DbSet<Assignment> Assignments => Set<Assignment>();
    public DbSet<Command> Commands => Set<Command>();
    public DbSet<EventEntry> Events => Set<EventEntry>();
    public DbSet<Deposit> Deposits => Set<Deposit>();
    public DbSet<StorageEntry> StorageLocations => Set<StorageEntry>();
    public DbSet<ProjectOpening> ProjectOpenings => Set<ProjectOpening>();
    public DbSet<MetricSample> MetricSamples => Set<MetricSample>();
    public DbSet<ConfigurationRevision> ConfigurationRevisions => Set<ConfigurationRevision>();
    public DbSet<InboxEntry> Inbox => Set<InboxEntry>();
    public DbSet<AllowedServer> AllowedServers => Set<AllowedServer>();
    public DbSet<DispatchEntry> DispatchLog => Set<DispatchEntry>();

    /// <summary>Sin registro de EF: ni consultas, ni parámetros, ni la cadena de conexión llegan a la salida.</summary>
    public static DbContextOptions<OrchestratorContext> Options(NpgsqlDataSource source, string? historySchema = null) =>
        new DbContextOptionsBuilder<OrchestratorContext>()
            .UseNpgsql(source, o => o.MigrationsHistoryTable(HistoryTable, historySchema))
            .UseQueryTrackingBehavior(QueryTrackingBehavior.NoTracking)
            .Options;

    // Solo los índices declarados aquí: EF añadiría uno por cada clave foránea.
    protected override void ConfigureConventions(ModelConfigurationBuilder builder) =>
        builder.Conventions.Remove(typeof(ForeignKeyIndexConvention));

    protected override void OnModelCreating(ModelBuilder model)
    {
        model.Entity<Project>(e =>
        {
            e.ToTable("projects", t =>
            {
                t.HasCheckConstraint("projects_status_check", "status IN ('created','running','paused','stopped','completed')");
                t.HasCheckConstraint("projects_layer_height_check", "layer_height > 0");
                t.HasCheckConstraint("projects_sector_size_check", "sector_size > 0");
                t.HasCheckConstraint("projects_ramp_side_check", "ramp_side IN ('north','south','east','west')");
                t.HasCheckConstraint("projects_check", "min_x <= max_x AND min_y <= max_y AND min_z <= max_z");
            });
            e.HasKey(x => x.Id).HasName("projects_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.Name).HasColumnName("name");
            e.Property(x => x.Status).HasColumnName("status");
            e.Property(x => x.MinX).HasColumnName("min_x");
            e.Property(x => x.MinY).HasColumnName("min_y");
            e.Property(x => x.MinZ).HasColumnName("min_z");
            e.Property(x => x.MaxX).HasColumnName("max_x");
            e.Property(x => x.MaxY).HasColumnName("max_y");
            e.Property(x => x.MaxZ).HasColumnName("max_z");
            e.Property(x => x.LayerHeight).HasColumnName("layer_height");
            e.Property(x => x.SectorSize).HasColumnName("sector_size");
            e.Property(x => x.RepairWalls).HasColumnName("repair_walls");
            e.Property(x => x.RampSide).HasColumnName("ramp_side");
            e.Property(x => x.Revision).HasColumnName("revision").HasDefaultValue(1);
            e.Property(x => x.QuotaReachedAt).HasColumnName("quota_reached_at");
            e.Property(x => x.CreatedAt).HasColumnName("created_at");
            e.Property(x => x.Version).HasColumnName("version").HasDefaultValue(0L);
            e.Property(x => x.Server).HasColumnName("server");
        });

        model.Entity<AllowedServer>(e =>
        {
            e.ToTable("allowed_servers");
            e.HasKey(x => x.Address).HasName("allowed_servers_pkey");
            e.Property(x => x.Address).HasColumnName("address").ValueGeneratedNever();
        });

        model.Entity<Layer>(e =>
        {
            e.ToTable("layers", t =>
            {
                t.HasCheckConstraint("layers_status_check", "status IN ('locked','mining','verifying','verified')");
            });
            e.HasKey(x => x.Id).HasName("layers_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.ProjectId).HasColumnName("project_id");
            e.Property(x => x.Number).HasColumnName("number");
            e.Property(x => x.MinY).HasColumnName("min_y");
            e.Property(x => x.MaxY).HasColumnName("max_y");
            e.Property(x => x.Status).HasColumnName("status");
            e.HasAlternateKey(x => new { x.ProjectId, x.Number }).HasName("layers_project_id_number_key");
            e.HasOne(x => x.Project).WithMany().HasForeignKey(x => x.ProjectId)
                .HasConstraintName("layers_project_id_fkey").OnDelete(DeleteBehavior.NoAction);
        });

        model.Entity<Sector>(e =>
        {
            e.ToTable("sectors", t =>
            {
                t.HasCheckConstraint("sectors_status_check", "status IN ('pending','mining','mined','verifying','verified')");
            });
            e.HasKey(x => x.Id).HasName("sectors_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.LayerId).HasColumnName("layer_id");
            e.Property(x => x.Ix).HasColumnName("ix");
            e.Property(x => x.Iz).HasColumnName("iz");
            e.Property(x => x.MinX).HasColumnName("min_x");
            e.Property(x => x.MinZ).HasColumnName("min_z");
            e.Property(x => x.MaxX).HasColumnName("max_x");
            e.Property(x => x.MaxZ).HasColumnName("max_z");
            e.Property(x => x.Status).HasColumnName("status").HasDefaultValue("pending");
            e.Property(x => x.Generation).HasColumnName("generation").HasDefaultValue(0);
            e.Property(x => x.ReworkCount).HasColumnName("rework_count").HasDefaultValue(0);
            e.Property(x => x.BlocksCleared).HasColumnName("blocks_cleared").HasDefaultValue(0);
            e.Property(x => x.Recheck).HasColumnName("recheck").HasDefaultValue(false);
            e.HasAlternateKey(x => new { x.LayerId, x.Ix, x.Iz }).HasName("sectors_layer_id_ix_iz_key");
            e.HasOne(x => x.Layer).WithMany().HasForeignKey(x => x.LayerId)
                .HasConstraintName("sectors_layer_id_fkey").OnDelete(DeleteBehavior.NoAction);
        });

        model.Entity<Worker>(e =>
        {
            e.ToTable("workers");
            e.HasKey(x => x.Id).HasName("workers_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.Name).HasColumnName("name");
            e.Property(x => x.TokenHash).HasColumnName("token_hash");
            e.Property(x => x.State).HasColumnName("state").HasDefaultValue("IDLE");
            e.Property(x => x.StateSession).HasColumnName("state_session");
            e.Property(x => x.StateSeq).HasColumnName("state_seq").HasDefaultValue(0L);
            e.Property(x => x.LastLayer).HasColumnName("last_layer");
            e.Property(x => x.LastIx).HasColumnName("last_ix");
            e.Property(x => x.LastIz).HasColumnName("last_iz");
            e.Property(x => x.LastSeenAt).HasColumnName("last_seen_at");
            e.Property(x => x.ProgressSavedAt).HasColumnName("progress_saved_at");
            e.Property(x => x.CreatedAt).HasColumnName("created_at");
            e.Property(x => x.DeadAt).HasColumnName("dead_at");
            e.HasAlternateKey(x => x.Name).HasName("workers_name_key");
            e.HasAlternateKey(x => x.TokenHash).HasName("workers_token_hash_key");
        });

        model.Entity<WorkerSession>(e =>
        {
            e.ToTable("worker_sessions");
            e.HasKey(x => x.Id).HasName("worker_sessions_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.WorkerId).HasColumnName("worker_id");
            e.Property(x => x.ConnectedAt).HasColumnName("connected_at");
            e.Property(x => x.DisconnectedAt).HasColumnName("disconnected_at");
            e.HasOne<Worker>().WithMany().HasForeignKey(x => x.WorkerId)
                .HasConstraintName("worker_sessions_worker_id_fkey").OnDelete(DeleteBehavior.NoAction);
        });

        model.Entity<Assignment>(e =>
        {
            e.ToTable("assignments", t =>
            {
                t.HasCheckConstraint("assignments_kind_check", "kind IN ('mine','verify')");
                t.HasCheckConstraint("assignments_end_reason_check", "end_reason IN ('completed','stopped','expired')");
            });
            e.HasKey(x => x.Id).HasName("assignments_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.SectorId).HasColumnName("sector_id");
            e.Property(x => x.WorkerId).HasColumnName("worker_id");
            e.Property(x => x.Generation).HasColumnName("generation");
            e.Property(x => x.Kind).HasColumnName("kind");
            e.Property(x => x.LeaseExpiresAt).HasColumnName("lease_expires_at");
            e.Property(x => x.AcknowledgedAt).HasColumnName("acknowledged_at");
            e.Property(x => x.BlocksCleared).HasColumnName("blocks_cleared").HasDefaultValue(0);
            e.Property(x => x.CreatedAt).HasColumnName("created_at");
            e.Property(x => x.EndedAt).HasColumnName("ended_at");
            e.Property(x => x.EndReason).HasColumnName("end_reason");
            e.HasAlternateKey(x => new { x.SectorId, x.Generation }).HasName("assignments_sector_id_generation_key");
            e.HasOne(x => x.Sector).WithMany().HasForeignKey(x => x.SectorId)
                .HasConstraintName("assignments_sector_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasOne<Worker>().WithMany().HasForeignKey(x => x.WorkerId)
                .HasConstraintName("assignments_worker_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasIndex(x => x.SectorId, "assignments_active_sector").IsUnique().HasFilter("ended_at IS NULL");
            e.HasIndex(x => x.WorkerId, "assignments_active_worker").IsUnique().HasFilter("ended_at IS NULL");
        });

        model.Entity<Command>(e =>
        {
            e.ToTable("commands", t =>
            {
                t.HasCheckConstraint("commands_kind_check", "kind IN ('pause','resume','stop','reactivate')");
            });
            e.HasKey(x => x.Id).HasName("commands_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.ProjectId).HasColumnName("project_id");
            e.Property(x => x.WorkerId).HasColumnName("worker_id");
            e.Property(x => x.Kind).HasColumnName("kind");
            e.Property(x => x.CreatedAt).HasColumnName("created_at");
            e.Property(x => x.SentAt).HasColumnName("sent_at");
            e.Property(x => x.AcknowledgedAt).HasColumnName("acknowledged_at");
            e.Property(x => x.SupersededAt).HasColumnName("superseded_at");
            e.HasOne<Project>().WithMany().HasForeignKey(x => x.ProjectId)
                .HasConstraintName("commands_project_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasOne<Worker>().WithMany().HasForeignKey(x => x.WorkerId)
                .HasConstraintName("commands_worker_id_fkey").OnDelete(DeleteBehavior.NoAction);
        });

        model.Entity<EventEntry>(e =>
        {
            e.ToTable("events");
            e.HasKey(x => x.Id).HasName("events_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.ProjectId).HasColumnName("project_id");
            e.Property(x => x.WorkerId).HasColumnName("worker_id");
            e.Property(x => x.SectorId).HasColumnName("sector_id");
            e.Property(x => x.Kind).HasColumnName("kind");
            e.Property(x => x.CreatedAt).HasColumnName("created_at");
            e.HasOne<Project>().WithMany().HasForeignKey(x => x.ProjectId)
                .HasConstraintName("events_project_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasOne<Worker>().WithMany().HasForeignKey(x => x.WorkerId)
                .HasConstraintName("events_worker_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasOne(x => x.Sector).WithMany().HasForeignKey(x => x.SectorId)
                .HasConstraintName("events_sector_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasIndex(x => new { x.ProjectId, x.Kind, x.Id }, "events_project_kind");
        });

        model.Entity<Deposit>(e =>
        {
            e.ToTable("deposits", t =>
            {
                t.HasCheckConstraint("deposits_count_check", "count > 0");
            });
            e.HasKey(x => x.Id).HasName("deposits_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.ProjectId).HasColumnName("project_id");
            e.Property(x => x.WorkerId).HasColumnName("worker_id");
            e.Property(x => x.MessageId).HasColumnName("message_id");
            e.Property(x => x.Item).HasColumnName("item");
            e.Property(x => x.Count).HasColumnName("count");
            e.Property(x => x.IsStone).HasColumnName("is_stone");
            e.Property(x => x.CreatedAt).HasColumnName("created_at");
            e.HasOne<Project>().WithMany().HasForeignKey(x => x.ProjectId)
                .HasConstraintName("deposits_project_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasOne<Worker>().WithMany().HasForeignKey(x => x.WorkerId)
                .HasConstraintName("deposits_worker_id_fkey").OnDelete(DeleteBehavior.NoAction);
        });

        model.Entity<StorageEntry>(e =>
        {
            e.ToTable("storage_locations", t =>
            {
                t.HasCheckConstraint("storage_locations_category_check", "category IN ('stone','valuables','potions','food','tools','lava','crafting','safe')");
            });
            e.HasKey(x => x.Id).HasName("storage_locations_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.ProjectId).HasColumnName("project_id");
            e.Property(x => x.Category).HasColumnName("category");
            e.Property(x => x.ChestX).HasColumnName("chest_x");
            e.Property(x => x.ChestY).HasColumnName("chest_y");
            e.Property(x => x.ChestZ).HasColumnName("chest_z");
            e.Property(x => x.StandX).HasColumnName("stand_x");
            e.Property(x => x.StandY).HasColumnName("stand_y");
            e.Property(x => x.StandZ).HasColumnName("stand_z");
            e.HasOne<Project>().WithMany().HasForeignKey(x => x.ProjectId)
                .HasConstraintName("storage_locations_project_id_fkey").OnDelete(DeleteBehavior.NoAction);
        });

        model.Entity<ProjectOpening>(e =>
        {
            e.ToTable("project_openings", t =>
            {
                t.HasCheckConstraint("project_openings_check", "min_x <= max_x AND min_y <= max_y AND min_z <= max_z");
            });
            e.HasKey(x => x.Id).HasName("project_openings_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.ProjectId).HasColumnName("project_id");
            e.Property(x => x.MinX).HasColumnName("min_x");
            e.Property(x => x.MinY).HasColumnName("min_y");
            e.Property(x => x.MinZ).HasColumnName("min_z");
            e.Property(x => x.MaxX).HasColumnName("max_x");
            e.Property(x => x.MaxY).HasColumnName("max_y");
            e.Property(x => x.MaxZ).HasColumnName("max_z");
            e.HasOne<Project>().WithMany().HasForeignKey(x => x.ProjectId)
                .HasConstraintName("project_openings_project_id_fkey").OnDelete(DeleteBehavior.NoAction);
        });

        model.Entity<MetricSample>(e =>
        {
            e.ToTable("metric_samples");
            e.HasKey(x => x.Id).HasName("metric_samples_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.WorkerId).HasColumnName("worker_id");
            e.Property(x => x.AssignmentId).HasColumnName("assignment_id");
            e.Property(x => x.BlocksCleared).HasColumnName("blocks_cleared");
            e.Property(x => x.SampledAt).HasColumnName("sampled_at");
            e.HasOne<Worker>().WithMany().HasForeignKey(x => x.WorkerId)
                .HasConstraintName("metric_samples_worker_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasOne(x => x.Assignment).WithMany().HasForeignKey(x => x.AssignmentId)
                .HasConstraintName("metric_samples_assignment_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasIndex(x => x.SampledAt, "metric_samples_sampled");
            e.HasIndex(x => x.AssignmentId, "metric_samples_assignment");
        });

        model.Entity<ConfigurationRevision>(e =>
        {
            e.ToTable("configuration_revisions", t =>
            {
                t.HasCheckConstraint("configuration_revisions_active_workers_check", "active_workers > 0");
                t.HasCheckConstraint("configuration_revisions_max_blocks_per_second_check", "max_blocks_per_second > 0 AND max_blocks_per_second <= 20");
                t.HasCheckConstraint("configuration_revisions_stone_quota_check", "stone_quota > 0");
                t.HasCheckConstraint("configuration_revisions_cobble_quota_check", "cobble_quota > 0");
            });
            e.HasKey(x => new { x.ProjectId, x.Revision }).HasName("configuration_revisions_pkey");
            e.Property(x => x.ProjectId).HasColumnName("project_id").ValueGeneratedNever();
            e.Property(x => x.Revision).HasColumnName("revision").ValueGeneratedNever();
            e.Property(x => x.ActiveWorkers).HasColumnName("active_workers");
            e.Property(x => x.MaxBlocksPerSecond).HasColumnName("max_blocks_per_second");
            e.Property(x => x.StoneQuota).HasColumnName("stone_quota");
            // El valor por defecto es para las revisiones anteriores a esta cuota.
            e.Property(x => x.CobbleQuota).HasColumnName("cobble_quota").HasDefaultValue(34560);
            e.Property(x => x.CreatedAt).HasColumnName("created_at");
            e.HasOne<Project>().WithMany().HasForeignKey(x => x.ProjectId)
                .HasConstraintName("configuration_revisions_project_id_fkey").OnDelete(DeleteBehavior.NoAction);
        });

        model.Entity<DispatchEntry>(e =>
        {
            e.ToTable("dispatch_log");
            e.HasKey(x => x.Id).HasName("dispatch_log_pkey");
            e.Property(x => x.Id).HasColumnName("id").UseIdentityAlwaysColumn();
            e.Property(x => x.ProjectId).HasColumnName("project_id");
            e.Property(x => x.Signature).HasColumnName("signature");
            e.Property(x => x.Body).HasColumnName("body").HasColumnType("jsonb");
            e.Property(x => x.CreatedAt).HasColumnName("created_at");
            e.HasOne<Project>().WithMany().HasForeignKey(x => x.ProjectId)
                .HasConstraintName("dispatch_log_project_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasIndex(x => new { x.ProjectId, x.Id }, "dispatch_log_project");
        });

        model.Entity<InboxEntry>(e =>
        {
            e.ToTable("inbox", t =>
            {
                t.HasCheckConstraint("inbox_status_check", "status IN ('ok','rejected')");
            });
            e.HasKey(x => new { x.WorkerId, x.MessageId }).HasName("inbox_pkey");
            e.Property(x => x.WorkerId).HasColumnName("worker_id").ValueGeneratedNever();
            e.Property(x => x.MessageId).HasColumnName("message_id").ValueGeneratedNever();
            e.Property(x => x.Status).HasColumnName("status");
            e.Property(x => x.Reason).HasColumnName("reason");
            e.Property(x => x.ReceivedAt).HasColumnName("received_at");
            e.HasOne<Worker>().WithMany().HasForeignKey(x => x.WorkerId)
                .HasConstraintName("inbox_worker_id_fkey").OnDelete(DeleteBehavior.NoAction);
            e.HasIndex(x => x.ReceivedAt, "inbox_received");
        });
    }
}
