package dev.benchclient.sim.batch;

import java.util.List;
import java.util.Map;

/**
 * @param states  ticks por estado
 * @param blocks  bloques rotos por tipo
 * @param lost    objetos perdidos por tipo
 * @param metrics cualquier otra cifra que sirva de objetivo o de restricción
 * @param used    el valor de cada parámetro que la simulación leyó, incluidos los que tomó por defecto
 */
public record MapResult(long ticks, Map<String, Long> states, Map<String, Long> blocks, Map<String, Long> lost,
	List<Ore> ores, Map<String, Double> metrics, Map<String, Object> used) {

	/** Dónde apareció respecto del área. */
	public enum Zone { INTERIOR, WALL, CORNER, FLOOR }

	/**
	 * Un mineral. `height`: y sobre el suelo del área. `depth`: bloques hacia dentro de la pared o del suelo (0 en el
	 * interior). `distance`: del worker al aparecer. `mined`: tick en que se picó, o -1. `cost`: ticks atribuidos.
	 */
	public record Ore(int x, int y, int z, String type, Zone zone, int height, int depth, double distance,
		long appeared, long mined, double cost) {

		/** Zona, altura y profundidad de una casilla respecto del área (extremos incluidos). */
		public static Ore at(int x, int y, int z, String type, int[] min, int[] max, double distance, long appeared,
			long mined, double cost) {
			int dx = Math.max(0, Math.max(min[0] - x, x - max[0]));
			int dz = Math.max(0, Math.max(min[2] - z, z - max[2]));
			int below = Math.max(0, min[1] - y);
			Zone zone = below > 0 ? Zone.FLOOR : dx > 0 && dz > 0 ? Zone.CORNER : dx + dz > 0 ? Zone.WALL : Zone.INTERIOR;
			return new Ore(x, y, z, type, zone, y - min[1], Math.max(below, Math.max(dx, dz)), distance, appeared, mined, cost);
		}
	}
}
