package dev.benchclient.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Los bloques de una zona: un número por casilla y una paleta, sin objetos por bloque. Lo que queda fuera, y lo que
 * nunca se ha visto, es desconocido.
 */
public final class BlockWorld {
	private static final short UNKNOWN = 0;

	private final int minX, minY, minZ, width, height, depth;
	private final short[] cells;
	private final List<String> names = new ArrayList<>();
	private final List<double[][]> shapes = new ArrayList<>();
	private final Map<String, Short> ids = new HashMap<>();
	/** Estados sin forma conocida y cuántas veces se pusieron: no chocan y se avisa de ellos. */
	private final Map<String, Integer> unsupported = new TreeMap<>();
	/** Se pone a true cuando una consulta toca algo desconocido o sin soporte. */
	private boolean blind;

	public BlockWorld(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		this.minX = minX;
		this.minY = minY;
		this.minZ = minZ;
		width = maxX - minX + 1;
		height = maxY - minY + 1;
		depth = maxZ - minZ + 1;
		cells = new short[width * height * depth];
		names.add("?");
		shapes.add(null);
	}

	private int index(int x, int y, int z) {
		int i = x - minX, j = y - minY, k = z - minZ;
		if (i < 0 || j < 0 || k < 0 || i >= width || j >= height || k >= depth) return -1;
		return (j * depth + k) * width + i;
	}

	public void set(int x, int y, int z, String state) {
		int at = index(x, y, z);
		if (at < 0) return;
		if (state.equals("?")) {
			cells[at] = UNKNOWN;
			return;
		}
		Short id = ids.get(state);
		if (id == null) {
			id = (short) names.size();
			names.add(state);
			shapes.add(Shapes.of(state));
			ids.put(state, id);
		}
		if (shapes.get(id) == null) unsupported.merge(state, 1, Integer::sum);
		cells[at] = id;
	}

	/** El estado de la casilla, o `?`. */
	public String state(int x, int y, int z) {
		int at = index(x, y, z);
		return at < 0 ? "?" : names.get(cells[at]);
	}

	public Map<String, Integer> unsupported() {
		return unsupported;
	}

	/** Alguna consulta desde la última vez tocó algo que no se sabe. */
	public boolean takeBlind() {
		boolean taken = blind;
		blind = false;
		return taken;
	}

	/** Añade a `into` las cajas de los bloques que tocan `area`. */
	public void collisions(Box area, List<Box> into) {
		int fromX = floor(area.minX() - 1e-7), toX = floor(area.maxX() + 1e-7);
		int fromY = floor(area.minY() - 1e-7), toY = floor(area.maxY() + 1e-7);
		int fromZ = floor(area.minZ() - 1e-7), toZ = floor(area.maxZ() + 1e-7);
		for (int y = fromY; y <= toY; y++) {
			for (int z = fromZ; z <= toZ; z++) {
				for (int x = fromX; x <= toX; x++) {
					int at = index(x, y, z);
					double[][] boxes = at < 0 ? null : shapes.get(cells[at]);
					if (boxes == null) {
						blind = true;
						continue;
					}
					for (double[] b : boxes) into.add(new Box(x + b[0], y + b[1], z + b[2], x + b[3], y + b[4], z + b[5]));
				}
			}
		}
	}

	/** Cubo entero y macizo: asfixia al que se meta. */
	public boolean full(int x, int y, int z) {
		int at = index(x, y, z);
		double[][] boxes = at < 0 ? null : shapes.get(cells[at]);
		if (boxes == null || boxes.length != 1) return false;
		double[] b = boxes[0];
		return b[0] == 0 && b[1] == 0 && b[2] == 0 && b[3] == 1 && b[4] == 1 && b[5] == 1;
	}

	static int floor(double value) {
		return (int) Math.floor(value);
	}
}
