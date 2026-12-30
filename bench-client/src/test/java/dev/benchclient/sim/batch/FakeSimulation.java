package dev.benchclient.sim.batch;

import dev.benchclient.sim.ore.VeinField;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ficticia: rompe un sector en orden con las vetas reales y cobra `coste` ticks por bloque. Solo mide el ejecutor;
 * sus tiempos no dicen nada del worker.
 */
public final class FakeSimulation implements Simulation {
	@Override
	public MapResult run(long seed, Map<String, Object> config, Trace trace) {
		double cost = (double) config.getOrDefault("coste", 2.0);
		int side = ((Double) config.getOrDefault("lado", 16.0)).intValue();
		VeinField field = VeinField.of(seed, config);
		int[] min = {0, 0, 0}, max = {side - 1, 4, side - 1};
		Map<VeinField.Cell, String> world = new HashMap<>();
		List<MapResult.Ore> ores = new ArrayList<>();
		Map<String, Long> blocks = new LinkedHashMap<>();
		double ticks = 0;
		for (int y = 4; y >= 0; y--)
			for (int z = 0; z < side; z++)
				for (int x = 0; x < side; x++) {
					String block = world.getOrDefault(new VeinField.Cell(x, y, z), "minecraft:stone");
					ticks += cost;
					blocks.merge(block, 1L, Long::sum);
					world.put(new VeinField.Cell(x, y, z), "air");
					if (trace != null) trace.line("{\"t\":" + (long) ticks + ",\"p\":[" + x + "," + y + "," + z + "]}");
					if (!block.equals("minecraft:stone")) continue;
					VeinField.Vein vein = field.onBreak(x, y, z, (a, b, c) -> !world.containsKey(new VeinField.Cell(a, b, c)));
					if (vein == null) continue;
					for (VeinField.Cell c : vein.cells()) {
						world.put(c, vein.block());
						ores.add(MapResult.Ore.at(c.x(), c.y(), c.z(), vein.block(), min, max, 2, (long) ticks, -1, cost));
					}
				}
		return new MapResult((long) ticks, Map.of("MINING", (long) ticks), blocks, Map.of(), ores, Map.of(),
			Map.of("coste", cost, "lado", (double) side));
	}
}
