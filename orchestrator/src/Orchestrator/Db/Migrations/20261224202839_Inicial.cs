using System;
using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql.EntityFrameworkCore.PostgreSQL.Metadata;

#nullable disable

namespace Orchestrator.Db.Migrations
{
    /// <inheritdoc />
    public partial class Inicial : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.CreateTable(
                name: "projects",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    name = table.Column<string>(type: "text", nullable: false),
                    status = table.Column<string>(type: "text", nullable: false),
                    min_x = table.Column<int>(type: "integer", nullable: false),
                    min_y = table.Column<int>(type: "integer", nullable: false),
                    min_z = table.Column<int>(type: "integer", nullable: false),
                    max_x = table.Column<int>(type: "integer", nullable: false),
                    max_y = table.Column<int>(type: "integer", nullable: false),
                    max_z = table.Column<int>(type: "integer", nullable: false),
                    layer_height = table.Column<int>(type: "integer", nullable: false),
                    sector_size = table.Column<int>(type: "integer", nullable: false),
                    revision = table.Column<int>(type: "integer", nullable: false, defaultValue: 1),
                    quota_reached_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true),
                    created_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    version = table.Column<long>(type: "bigint", nullable: false, defaultValue: 0L)
                },
                constraints: table =>
                {
                    table.PrimaryKey("projects_pkey", x => x.id);
                    table.CheckConstraint("projects_check", "min_x <= max_x AND min_y <= max_y AND min_z <= max_z");
                    table.CheckConstraint("projects_layer_height_check", "layer_height > 0");
                    table.CheckConstraint("projects_sector_size_check", "sector_size > 0");
                    table.CheckConstraint("projects_status_check", "status IN ('created','running','paused','stopped','completed')");
                });

            migrationBuilder.CreateTable(
                name: "workers",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    name = table.Column<string>(type: "text", nullable: false),
                    token_hash = table.Column<byte[]>(type: "bytea", nullable: false),
                    state = table.Column<string>(type: "text", nullable: false, defaultValue: "IDLE"),
                    state_session = table.Column<long>(type: "bigint", nullable: true),
                    state_seq = table.Column<long>(type: "bigint", nullable: false, defaultValue: 0L),
                    last_layer = table.Column<long>(type: "bigint", nullable: true),
                    last_ix = table.Column<int>(type: "integer", nullable: true),
                    last_iz = table.Column<int>(type: "integer", nullable: true),
                    last_seen_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true),
                    progress_saved_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true),
                    created_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("workers_pkey", x => x.id);
                    table.UniqueConstraint("workers_name_key", x => x.name);
                    table.UniqueConstraint("workers_token_hash_key", x => x.token_hash);
                });

            migrationBuilder.CreateTable(
                name: "configuration_revisions",
                columns: table => new
                {
                    project_id = table.Column<long>(type: "bigint", nullable: false),
                    revision = table.Column<int>(type: "integer", nullable: false),
                    active_workers = table.Column<int>(type: "integer", nullable: false),
                    max_blocks_per_second = table.Column<double>(type: "double precision", nullable: false),
                    stone_quota = table.Column<int>(type: "integer", nullable: false),
                    created_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("configuration_revisions_pkey", x => new { x.project_id, x.revision });
                    table.CheckConstraint("configuration_revisions_active_workers_check", "active_workers > 0");
                    table.CheckConstraint("configuration_revisions_max_blocks_per_second_check", "max_blocks_per_second > 0 AND max_blocks_per_second <= 20");
                    table.CheckConstraint("configuration_revisions_stone_quota_check", "stone_quota > 0");
                    table.ForeignKey(
                        name: "configuration_revisions_project_id_fkey",
                        column: x => x.project_id,
                        principalTable: "projects",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "layers",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    project_id = table.Column<long>(type: "bigint", nullable: false),
                    number = table.Column<int>(type: "integer", nullable: false),
                    min_y = table.Column<int>(type: "integer", nullable: false),
                    max_y = table.Column<int>(type: "integer", nullable: false),
                    status = table.Column<string>(type: "text", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("layers_pkey", x => x.id);
                    table.UniqueConstraint("layers_project_id_number_key", x => new { x.project_id, x.number });
                    table.CheckConstraint("layers_status_check", "status IN ('locked','mining','verifying','verified')");
                    table.ForeignKey(
                        name: "layers_project_id_fkey",
                        column: x => x.project_id,
                        principalTable: "projects",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "storage_locations",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    project_id = table.Column<long>(type: "bigint", nullable: false),
                    category = table.Column<string>(type: "text", nullable: false),
                    chest_x = table.Column<int>(type: "integer", nullable: false),
                    chest_y = table.Column<int>(type: "integer", nullable: false),
                    chest_z = table.Column<int>(type: "integer", nullable: false),
                    stand_x = table.Column<int>(type: "integer", nullable: false),
                    stand_y = table.Column<int>(type: "integer", nullable: false),
                    stand_z = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("storage_locations_pkey", x => x.id);
                    table.CheckConstraint("storage_locations_category_check", "category IN ('stone','valuables','potions','food','tools')");
                    table.ForeignKey(
                        name: "storage_locations_project_id_fkey",
                        column: x => x.project_id,
                        principalTable: "projects",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "commands",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    project_id = table.Column<long>(type: "bigint", nullable: false),
                    worker_id = table.Column<long>(type: "bigint", nullable: false),
                    kind = table.Column<string>(type: "text", nullable: false),
                    created_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    sent_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    acknowledged_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true),
                    superseded_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("commands_pkey", x => x.id);
                    table.CheckConstraint("commands_kind_check", "kind IN ('pause','resume','stop')");
                    table.ForeignKey(
                        name: "commands_project_id_fkey",
                        column: x => x.project_id,
                        principalTable: "projects",
                        principalColumn: "id");
                    table.ForeignKey(
                        name: "commands_worker_id_fkey",
                        column: x => x.worker_id,
                        principalTable: "workers",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "deposits",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    project_id = table.Column<long>(type: "bigint", nullable: false),
                    worker_id = table.Column<long>(type: "bigint", nullable: false),
                    message_id = table.Column<string>(type: "text", nullable: false),
                    item = table.Column<string>(type: "text", nullable: false),
                    count = table.Column<int>(type: "integer", nullable: false),
                    is_stone = table.Column<bool>(type: "boolean", nullable: false),
                    created_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("deposits_pkey", x => x.id);
                    table.CheckConstraint("deposits_count_check", "count > 0");
                    table.ForeignKey(
                        name: "deposits_project_id_fkey",
                        column: x => x.project_id,
                        principalTable: "projects",
                        principalColumn: "id");
                    table.ForeignKey(
                        name: "deposits_worker_id_fkey",
                        column: x => x.worker_id,
                        principalTable: "workers",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "inbox",
                columns: table => new
                {
                    worker_id = table.Column<long>(type: "bigint", nullable: false),
                    message_id = table.Column<string>(type: "text", nullable: false),
                    status = table.Column<string>(type: "text", nullable: false),
                    reason = table.Column<string>(type: "text", nullable: true),
                    received_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("inbox_pkey", x => new { x.worker_id, x.message_id });
                    table.CheckConstraint("inbox_status_check", "status IN ('ok','rejected')");
                    table.ForeignKey(
                        name: "inbox_worker_id_fkey",
                        column: x => x.worker_id,
                        principalTable: "workers",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "worker_sessions",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    worker_id = table.Column<long>(type: "bigint", nullable: false),
                    connected_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    disconnected_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("worker_sessions_pkey", x => x.id);
                    table.ForeignKey(
                        name: "worker_sessions_worker_id_fkey",
                        column: x => x.worker_id,
                        principalTable: "workers",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "sectors",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    layer_id = table.Column<long>(type: "bigint", nullable: false),
                    ix = table.Column<int>(type: "integer", nullable: false),
                    iz = table.Column<int>(type: "integer", nullable: false),
                    min_x = table.Column<int>(type: "integer", nullable: false),
                    min_z = table.Column<int>(type: "integer", nullable: false),
                    max_x = table.Column<int>(type: "integer", nullable: false),
                    max_z = table.Column<int>(type: "integer", nullable: false),
                    status = table.Column<string>(type: "text", nullable: false, defaultValue: "pending"),
                    generation = table.Column<int>(type: "integer", nullable: false, defaultValue: 0),
                    rework_count = table.Column<int>(type: "integer", nullable: false, defaultValue: 0),
                    blocks_cleared = table.Column<int>(type: "integer", nullable: false, defaultValue: 0),
                    recheck = table.Column<bool>(type: "boolean", nullable: false, defaultValue: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("sectors_pkey", x => x.id);
                    table.UniqueConstraint("sectors_layer_id_ix_iz_key", x => new { x.layer_id, x.ix, x.iz });
                    table.CheckConstraint("sectors_status_check", "status IN ('pending','mining','mined','verifying','verified')");
                    table.ForeignKey(
                        name: "sectors_layer_id_fkey",
                        column: x => x.layer_id,
                        principalTable: "layers",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "assignments",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    sector_id = table.Column<long>(type: "bigint", nullable: false),
                    worker_id = table.Column<long>(type: "bigint", nullable: false),
                    generation = table.Column<int>(type: "integer", nullable: false),
                    kind = table.Column<string>(type: "text", nullable: false),
                    lease_expires_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    acknowledged_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true),
                    blocks_cleared = table.Column<int>(type: "integer", nullable: false, defaultValue: 0),
                    created_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false),
                    ended_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: true),
                    end_reason = table.Column<string>(type: "text", nullable: true)
                },
                constraints: table =>
                {
                    table.PrimaryKey("assignments_pkey", x => x.id);
                    table.UniqueConstraint("assignments_sector_id_generation_key", x => new { x.sector_id, x.generation });
                    table.CheckConstraint("assignments_end_reason_check", "end_reason IN ('completed','stopped','expired')");
                    table.CheckConstraint("assignments_kind_check", "kind IN ('mine','verify')");
                    table.ForeignKey(
                        name: "assignments_sector_id_fkey",
                        column: x => x.sector_id,
                        principalTable: "sectors",
                        principalColumn: "id");
                    table.ForeignKey(
                        name: "assignments_worker_id_fkey",
                        column: x => x.worker_id,
                        principalTable: "workers",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "events",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    project_id = table.Column<long>(type: "bigint", nullable: true),
                    worker_id = table.Column<long>(type: "bigint", nullable: true),
                    sector_id = table.Column<long>(type: "bigint", nullable: true),
                    kind = table.Column<string>(type: "text", nullable: false),
                    created_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("events_pkey", x => x.id);
                    table.ForeignKey(
                        name: "events_project_id_fkey",
                        column: x => x.project_id,
                        principalTable: "projects",
                        principalColumn: "id");
                    table.ForeignKey(
                        name: "events_sector_id_fkey",
                        column: x => x.sector_id,
                        principalTable: "sectors",
                        principalColumn: "id");
                    table.ForeignKey(
                        name: "events_worker_id_fkey",
                        column: x => x.worker_id,
                        principalTable: "workers",
                        principalColumn: "id");
                });

            migrationBuilder.CreateTable(
                name: "metric_samples",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    worker_id = table.Column<long>(type: "bigint", nullable: false),
                    assignment_id = table.Column<long>(type: "bigint", nullable: false),
                    blocks_cleared = table.Column<int>(type: "integer", nullable: false),
                    sampled_at = table.Column<DateTimeOffset>(type: "timestamp with time zone", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("metric_samples_pkey", x => x.id);
                    table.ForeignKey(
                        name: "metric_samples_assignment_id_fkey",
                        column: x => x.assignment_id,
                        principalTable: "assignments",
                        principalColumn: "id");
                    table.ForeignKey(
                        name: "metric_samples_worker_id_fkey",
                        column: x => x.worker_id,
                        principalTable: "workers",
                        principalColumn: "id");
                });

            migrationBuilder.CreateIndex(
                name: "assignments_active_sector",
                table: "assignments",
                column: "sector_id",
                unique: true,
                filter: "ended_at IS NULL");

            migrationBuilder.CreateIndex(
                name: "assignments_active_worker",
                table: "assignments",
                column: "worker_id",
                unique: true,
                filter: "ended_at IS NULL");

            migrationBuilder.CreateIndex(
                name: "events_project_kind",
                table: "events",
                columns: new[] { "project_id", "kind", "id" });

            migrationBuilder.CreateIndex(
                name: "inbox_received",
                table: "inbox",
                column: "received_at");

            migrationBuilder.CreateIndex(
                name: "metric_samples_assignment",
                table: "metric_samples",
                column: "assignment_id");

            migrationBuilder.CreateIndex(
                name: "metric_samples_sampled",
                table: "metric_samples",
                column: "sampled_at");

            // Un worker solo puede recibir trabajo de un proyecto: nunca hay dos en marcha o en pausa. Es un índice
            // sobre una expresión, que EF no sabe declarar en el modelo; es la única línea de SQL propia.
            migrationBuilder.Sql("CREATE UNIQUE INDEX projects_one_active ON projects ((true)) WHERE status IN ('running','paused');");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "commands");

            migrationBuilder.DropTable(
                name: "configuration_revisions");

            migrationBuilder.DropTable(
                name: "deposits");

            migrationBuilder.DropTable(
                name: "events");

            migrationBuilder.DropTable(
                name: "inbox");

            migrationBuilder.DropTable(
                name: "metric_samples");

            migrationBuilder.DropTable(
                name: "storage_locations");

            migrationBuilder.DropTable(
                name: "worker_sessions");

            migrationBuilder.DropTable(
                name: "assignments");

            migrationBuilder.DropTable(
                name: "sectors");

            migrationBuilder.DropTable(
                name: "workers");

            migrationBuilder.DropTable(
                name: "layers");

            migrationBuilder.DropTable(
                name: "projects");
        }
    }
}
