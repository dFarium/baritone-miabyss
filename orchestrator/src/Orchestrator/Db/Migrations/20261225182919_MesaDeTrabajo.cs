using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace Orchestrator.Db.Migrations
{
    /// <inheritdoc />
    public partial class MesaDeTrabajo : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "storage_locations_category_check",
                table: "storage_locations");

            migrationBuilder.AddCheckConstraint(
                name: "storage_locations_category_check",
                table: "storage_locations",
                sql: "category IN ('stone','valuables','potions','food','tools','lava','crafting')");
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropCheckConstraint(
                name: "storage_locations_category_check",
                table: "storage_locations");

            migrationBuilder.AddCheckConstraint(
                name: "storage_locations_category_check",
                table: "storage_locations",
                sql: "category IN ('stone','valuables','potions','food','tools','lava')");
        }
    }
}
