package dev.benchclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * El sitio de una corrida completa: el terreno en su cuenca, el nicho del depósito y el cuarto seguro. Repite
 * `bench/src/niche.ts` y `safe.ts` (la rampa no), para que el simulador reciba la misma configuración que el juego.
 */
final class SimSite {
	/** Con qué se monta: `deposito` 0 es sin nicho (y sin nada de lo demás). */
	record Options(int deposit, boolean lava, boolean table, boolean tools, boolean potions, boolean food, boolean safe,
			int workers, int basin) {
	}

	/** Un cofre sencillo de la pared o la mesa, y la casilla donde pararse. */
	record Spot(BlockPos chest, BlockPos stand) {
	}

	private static final int MARGIN = 8;
	private static final int LAVA_GAP = 4;

	/** Las mitades izquierdas de los cofres dobles. */
	final List<BlockPos> chests = new ArrayList<>();
	Spot table, tools, potions, food;
	/** La lista `storage` y la de huecos tal como las da el orquestador. */
	final JsonArray storage = new JsonArray();
	final JsonArray openings = new JsonArray();

	/** Cajas que se vacían, como `[x0, y0, z0, x1, y1, z1]`. */
	private final List<int[]> carve = new ArrayList<>();
	private final List<Map.Entry<BlockPos, String>> blocks = new ArrayList<>();
	private final int[] min, max;
	private final int basin, west;

	SimSite(int[] min, int[] max, Options options) {
		this.min = min;
		this.max = max;
		this.basin = options.basin;
		int columns = Math.max(1, (options.workers + 1) / 2);
		west = Math.max(MARGIN, columns + 4);
		if (options.deposit > 0) niche(options);
		if (options.deposit > 0 && options.safe) safeRoom(options.workers, columns);
		for (int[] box : carve) openings.add(box(box));
	}

	private void niche(Options o) {
		int width = Math.max(3, 4 * o.deposit), y = min[1], back = min[2] - 4;
		for (int i = 0; i < 2 * o.deposit; i++) {
			BlockPos chest = new BlockPos(min[0] + 2 * i, y, back);
			chests.add(chest);
			site(i < o.deposit ? "stone" : "valuables", chest, chest.south());
			for (int half = 0; half < 2; half++) {
				blocks.add(Map.entry(chest.east(half), "minecraft:chest[facing=south,type=" + (half == 0 ? "right" : "left") + "]"));
			}
		}
		int lavaX = chests.getLast().getX() + 1 + LAVA_GAP;
		if (o.table) table = new Spot(new BlockPos(min[0] - 1, y, min[2] - 2), new BlockPos(min[0], y, min[2] - 2));
		if (o.tools) tools = new Spot(new BlockPos(min[0] - 1, y, min[2] - 3), new BlockPos(min[0], y, min[2] - 3));
		// Los cofres sencillos van en las casillas de pared que queden, en el orden de `niche.ts`.
		List<Spot> free = new ArrayList<>();
		for (int z : new int[] {min[2] - 2, min[2] - 3}) free.add(new Spot(new BlockPos(min[0] - 1, y, z), new BlockPos(min[0], y, z)));
		if (!o.lava) {
			for (int z : new int[] {min[2] - 2, min[2] - 3}) {
				free.add(new Spot(new BlockPos(min[0] + width, y, z), new BlockPos(min[0] + width - 1, y, z)));
			}
		}
		free.add(new Spot(new BlockPos(min[0] - 1, y, back), new BlockPos(min[0], y, min[2] - 3)));
		if (table != null) free.add(new Spot(table.chest.above(), table.stand));
		free.removeIf(s -> table != null && s.chest.equals(table.chest) || tools != null && s.chest.equals(tools.chest));
		int next = 0;
		if (o.potions) potions = free.get(next++);
		if (o.food) food = free.get(next++);

		carve.add(new int[] {min[0], y, back, min[0] + width - 1, y + 2, min[2] - 2});
		carve.add(new int[] {min[0], y, min[2] - 1, min[0] + 2, y + 2, min[2] - 1});
		if (o.lava) {
			carve.add(new int[] {lavaX, y, back, lavaX, y + 2, min[2] - 2});
			if (min[0] + width <= lavaX - 1) carve.add(new int[] {min[0] + width, y, back + 1, lavaX - 1, y + 2, min[2] - 2});
			blocks.add(Map.entry(new BlockPos(lavaX, y, back + 1), "minecraft:stone"));
			blocks.add(Map.entry(new BlockPos(lavaX, y, back), "minecraft:lava[level=0]"));
			site("lava", new BlockPos(lavaX, y, back), new BlockPos(lavaX, y, back + 2));
		}
		if (table != null) {
			blocks.add(Map.entry(table.chest, "minecraft:crafting_table"));
			site("crafting", table.chest, table.stand);
		}
		for (Spot s : new Spot[] {tools, potions, food}) {
			if (s == null) continue;
			BlockPos above = s.chest.above();
			carve.add(new int[] {above.getX(), above.getY(), above.getZ(), above.getX(), above.getY(), above.getZ()});
			blocks.add(Map.entry(s.chest, "minecraft:chest[facing=" + (s.stand.getX() > s.chest.getX() ? "east" : "west") + "]"));
			site(s == tools ? "tools" : s == potions ? "potions" : "food", s.chest, s.stand);
		}
	}

	private void safeRoom(int workers, int columns) {
		int y = min[1], z = min[2] - 1;
		BlockPos door = new BlockPos(min[0] - 2, y, z);
		carve.add(new int[] {door.getX() - columns, y, z - 1, door.getX() - 1, y + 1, z});
		carve.add(new int[] {door.getX(), y, z, door.getX(), y + 1, z});
		carve.add(new int[] {min[0] - 1, y, z, min[0] - 1, y + 1, z});
		for (int i = 0; i < 2; i++) {
			blocks.add(Map.entry(door.above(i), "minecraft:oak_door[facing=east,half=" + (i == 0 ? "lower" : "upper") + "]"));
		}
		for (int i = 0; i < workers; i++) {
			BlockPos stand = new BlockPos(door.getX() - 1 - i / 2, y, z - i % 2);
			site("safe", stand, stand);
		}
	}

	private void site(String category, BlockPos chest, BlockPos stand) {
		JsonObject entry = new JsonObject();
		entry.addProperty("category", category);
		entry.add("chest", point(chest.getX(), chest.getY(), chest.getZ()));
		entry.add("stand", point(stand.getX(), stand.getY(), stand.getZ()));
		storage.add(entry);
	}

	private static JsonObject point(int x, int y, int z) {
		JsonObject p = new JsonObject();
		p.addProperty("x", x);
		p.addProperty("y", y);
		p.addProperty("z", z);
		return p;
	}

	private static JsonObject box(int[] b) {
		JsonObject box = new JsonObject();
		box.add("min", point(b[0], b[1], b[2]));
		box.add("max", point(b[3], b[4], b[5]));
		return box;
	}

	/** Piedra hasta el borde de la cuenca, aire sobre el área, el nicho tallado y sus bloques. Cada llamada es una copia. */
	SimWorld world() {
		int rim = max[1] + basin;
		SimWorld world = new SimWorld(min[0] - west, min[1] - MARGIN, min[2] - MARGIN, max[0] + MARGIN, rim + MARGIN, max[2] + MARGIN);
		BlockState stone = Blocks.STONE.defaultBlockState(), air = Blocks.AIR.defaultBlockState();
		for (int y = world.minY; y <= world.maxY; y++)
			for (int z = world.minZ; z <= world.maxZ; z++)
				for (int x = world.minX; x <= world.maxX; x++) {
					boolean area = x >= min[0] && x <= max[0] && z >= min[2] && z <= max[2];
					world.set(new BlockPos(x, y, z), y <= (area ? max[1] : rim) ? stone : air);
				}
		for (int[] b : carve)
			for (BlockPos pos : BlockPos.betweenClosed(b[0], b[1], b[2], b[3], b[4], b[5])) world.set(pos, air);
		for (var each : blocks) world.set(each.getKey(), SimWorld.parse(each.getValue()));
		return world;
	}
}
