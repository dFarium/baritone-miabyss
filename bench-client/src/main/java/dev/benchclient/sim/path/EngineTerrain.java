package dev.benchclient.sim.path;

import dev.benchclient.sim.BlockWorld;
import dev.benchclient.sim.Shapes;
import java.util.IdentityHashMap;
import java.util.Map;

/** El mundo del motor del simulador visto por el buscador. */
public final class EngineTerrain implements Terrain {
	private final BlockWorld world;
	/** Los nombres salen de la paleta del mundo, siempre el mismo objeto: se interpretan una vez. */
	private final Map<String, Integer> codes = new IdentityHashMap<>();

	public EngineTerrain(BlockWorld world) {
		this.world = world;
	}

	@Override
	public int at(int x, int y, int z) {
		String state = world.state(x, y, z);
		Integer code = codes.get(state);
		if (code == null) {
			code = code(state);
			codes.put(state, code);
		}
		return code;
	}

	/** El código de un estado de bloque escrito como en las grabaciones. */
	public static int code(String state) {
		if (state.equals("?")) return UNLOADED;
		if (Shapes.fluid(state) || "true".equals(Shapes.property(state, "waterlogged"))) return LIQUID;
		double[][] boxes = Shapes.of(state);
		if (boxes == null) return OBSTACLE;
		if (boxes.length == 0) return AIR;
		double[] b = boxes[0];
		if (state.contains("_door[")) {
			int side = b[0] > 0.5 ? EAST : b[3] < 0.5 ? WEST : b[2] > 0.5 ? SOUTH : NORTH;
			return Terrain.door(side, "true".equals(Shapes.property(state, "open")));
		}
		boolean cube = boxes.length == 1 && b[0] == 0 && b[1] == 0 && b[2] == 0 && b[3] == 1 && b[4] == 1 && b[5] == 1;
		return cube ? SOLID : OBSTACLE;
	}
}
