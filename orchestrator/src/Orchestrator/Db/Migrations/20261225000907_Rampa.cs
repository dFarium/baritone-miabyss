using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace Orchestrator.Db.Migrations
{
    /// <inheritdoc />
    public partial class Rampa : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<string>(
                name: "ramp_side",
                table: "projects",
                type: "text",
                nullable: true);

            migrationBuilder.AddCheckConstraint(
                name: "projects_ramp_side_check",
                table: "projects",
                sql: "ramp_side IN ('north','south','east','west')");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "projects_ramp_side_check",
                table: "projects");

            migrationBuilder.DropColumn(
                name: "ramp_side",
                table: "projects");
        }
    }
}
