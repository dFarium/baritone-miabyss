using System;
using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace Orchestrator.Db.Migrations
{
    /// <inheritdoc />
    public partial class Seguridad : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "storage_locations_category_check",
                table: "storage_locations");

            migrationBuilder.DropCheckConstraint(
                name: "commands_kind_check",
                table: "commands");

            migrationBuilder.AddColumn<DateTimeOffset>(
                name: "dead_at",
                table: "workers",
                type: "timestamp with time zone",
                nullable: true);

            migrationBuilder.AddCheckConstraint(
                name: "storage_locations_category_check",
                table: "storage_locations",
                sql: "category IN ('stone','valuables','potions','food','tools','lava','crafting','safe')");

            migrationBuilder.AddCheckConstraint(
                name: "commands_kind_check",
                table: "commands",
                sql: "kind IN ('pause','resume','stop','reactivate')");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "storage_locations_category_check",
                table: "storage_locations");

            migrationBuilder.DropCheckConstraint(
                name: "commands_kind_check",
                table: "commands");

            migrationBuilder.DropColumn(
                name: "dead_at",
                table: "workers");

            migrationBuilder.AddCheckConstraint(
                name: "storage_locations_category_check",
                table: "storage_locations",
                sql: "category IN ('stone','valuables','potions','food','tools','lava','crafting')");

            migrationBuilder.AddCheckConstraint(
                name: "commands_kind_check",
                table: "commands",
                sql: "kind IN ('pause','resume','stop')");
        }
    }
}
