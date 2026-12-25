using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace Orchestrator.Db.Migrations
{
    /// <inheritdoc />
    public partial class CuotaCobble : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<int>(
                name: "cobble_quota",
                table: "configuration_revisions",
                type: "integer",
                nullable: false,
                defaultValue: 34560);

            migrationBuilder.AddCheckConstraint(
                name: "configuration_revisions_cobble_quota_check",
                table: "configuration_revisions",
                sql: "cobble_quota > 0");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "configuration_revisions_cobble_quota_check",
                table: "configuration_revisions");

            migrationBuilder.DropColumn(
                name: "cobble_quota",
                table: "configuration_revisions");
        }
    }
}
