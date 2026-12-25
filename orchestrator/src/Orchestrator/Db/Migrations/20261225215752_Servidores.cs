using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace Orchestrator.Db.Migrations
{
    /// <inheritdoc />
    public partial class Servidores : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<string>(
                name: "server",
                table: "projects",
                type: "text",
                nullable: true);

            migrationBuilder.CreateTable(
                name: "allowed_servers",
                columns: table => new
                {
                    address = table.Column<string>(type: "text", nullable: false)
                },
                constraints: table =>
                {
                    table.PrimaryKey("allowed_servers_pkey", x => x.address);
                });
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropTable(
                name: "allowed_servers");

            migrationBuilder.DropColumn(
                name: "server",
                table: "projects");
        }
    }
}
