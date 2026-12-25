using Microsoft.EntityFrameworkCore.Migrations;
using Npgsql.EntityFrameworkCore.PostgreSQL.Metadata;

#nullable disable

namespace Orchestrator.Db.Migrations
{
    /// <inheritdoc />
    public partial class Paredes : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<bool>(
                name: "repair_walls",
                table: "projects",
                type: "boolean",
                nullable: false,
                defaultValue: false);

            migrationBuilder.CreateTable(
                name: "project_openings",
                columns: table => new
                {
                    id = table.Column<long>(type: "bigint", nullable: false)
                        .Annotation("Npgsql:ValueGenerationStrategy", NpgsqlValueGenerationStrategy.IdentityAlwaysColumn),
                    project_id = table.Column<long>(type: "bigint", nullable: false),
                    min_x = table.Column<int>(type: "integer", nullable: false),
                    min_y = table.Column<int>(type: "integer", nullable: false),
                    min_z = table.Column<int>(type: "integer", nullable: false),
                    max_x = table.Column<int>(type: "integer", nullable: false),
                    max_y = table.Column<int>(type: "integer", nullable: false),
                    max_z = table.Column<int>(type: "integer", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("project_openings_pkey", x => x.id);
                    table.CheckConstraint("project_openings_check", "min_x <= max_x AND min_y <= max_y AND min_z <= max_z");
                    table.ForeignKey(
                        name: "project_openings_project_id_fkey",
                        column: x => x.project_id,
                        principalTable: "projects",
                        principalColumn: "id");
                });
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "project_openings");

            migrationBuilder.DropColumn(
                name: "repair_walls",
                table: "projects");
        }
    }
}
