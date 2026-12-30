package dev.benchclient.sim.ore;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Las vetas de Orey con el azar atado a la casilla rota: semilla + coordenadas deciden si hay premio, cuál, de qué
 * tamaño y en qué orden crece (docs/21, opción A). Las reglas salen de Orey 1.0.0 (`DropRoller.pickWeighted`,
 * `BlockPlacer.place`) y las cifras, de `bench/config/orey.yml`.
 *
 * <p>No guarda estado del mundo. Quien la usa solo debe llamarla al romper **piedra natural** (ni puesta por un
 * jugador ni por una veta) y aplicar la veta al **tick siguiente**, antes de calcular otra posterior.
 */
public final class VeinField {
	/** `place`: se pone como veta en la piedra vecina; si no, se sueltan `rolled` objetos en la casilla rota. */
	public record Drop(String block, double chance, int min, int max, boolean place) {}

	/** La tabla `layerone_default`, en su orden: el sorteo es por acumulado. */
	public static final List<Drop> LAYER_ONE = List.of(
		new Drop("minecraft:coal_ore", 0.01, 3, 10, true),
		new Drop("minecraft:iron_ore", 0.015, 1, 4, true),
		new Drop("minecraft:gravel", 0.005, 3, 12, false));

	public enum Growth {
		/** Como Orey: la casilla que ya no es piedra se salta y la veta sigue creciendo por otra hasta su tamaño. */
		OREY,
		/**
		 * La forma se decide como si todo fuera piedra y lo que ya no lo es se pierde. NO es lo que hace Orey; sirve
		 * para que la forma no dependa de lo ya picado.
		 */
		FIXED_SHAPE
	}

	/** Qué casillas admiten la veta: piedra natural. */
	public interface Rock {
		boolean natural(int x, int y, int z);
	}

	public record Cell(int x, int y, int z) {}

	/**
	 * Un premio. Cualquiera, puesto o no, hace además que la piedra rota **no suelte su objeto**.
	 * `rolled`: tamaño sorteado. `cells`: lo colocado, en orden. `skipped`: casillas probadas que ya no eran piedra.
	 */
	public record Vein(Cell origin, String block, boolean place, int rolled, List<Cell> cells, int skipped) {
		/** Lo que no llegó a ponerse. */
		public int lost() {
			return place ? rolled - cells.size() : 0;
		}

		/** Objetos que se sueltan en la casilla rota, al tick siguiente. */
		public int items() {
			return place ? 0 : rolled;
		}
	}

	/** El orden de `BlockPlacer.FACES`: arriba, abajo, norte, sur, este, oeste. */
	private static final int[][] FACES = {{0, 1, 0}, {0, -1, 0}, {0, 0, -1}, {0, 0, 1}, {1, 0, 0}, {-1, 0, 0}};

	private final long seed;
	private final Growth growth;
	private final List<Drop> drops;

	public VeinField(long seed) {
		this(seed, Growth.OREY, LAYER_ONE);
	}

	public VeinField(long seed, Growth growth, List<Drop> drops) {
		this.seed = seed;
		this.growth = growth;
		this.drops = List.copyOf(drops);
	}

	/**
	 * Desde la configuración de una variante. Claves, todas opcionales y con el valor de Orey por defecto:
	 * `vetas.crecimiento` (OREY o FIXED_SHAPE) y, para carbon, hierro y grava, `vetas.<x>.prob`, `.min` y `.max`.
	 */
	public static VeinField of(long seed, Map<String, ?> config) {
		String[] names = {"carbon", "hierro", "grava"};
		List<Drop> drops = new ArrayList<>(3);
		for (int i = 0; i < names.length; i++) {
			Drop base = LAYER_ONE.get(i);
			String key = "vetas." + names[i] + ".";
			drops.add(new Drop(base.block(), number(config, key + "prob", base.chance()),
				(int) number(config, key + "min", base.min()), (int) number(config, key + "max", base.max()), base.place()));
		}
		Object growth = config.get("vetas.crecimiento");
		return new VeinField(seed, growth == null ? Growth.OREY : Growth.valueOf(growth.toString()), drops);
	}

	private static double number(Map<String, ?> config, String key, double fallback) {
		Object value = config.get(key);
		return value == null ? fallback : ((Number) value).doubleValue();
	}

	/** El premio de esta casilla, o null. No depende del mundo. */
	public Drop dropAt(int x, int y, int z) {
		return pick(SplitMix.at(seed, x, y, z));
	}

	private Drop pick(SplitMix random) {
		double roll = random.nextDouble();
		double sum = 0;
		for (Drop drop : drops) {
			sum += drop.chance();
			if (roll < sum) return drop;
		}
		return null;
	}

	/** La veta que abre romper esta piedra, o null. La casilla rota nunca forma parte. */
	public Vein onBreak(int x, int y, int z, Rock rock) {
		SplitMix random = SplitMix.at(seed, x, y, z);
		Drop drop = pick(random);
		if (drop == null) return null;
		int amount = drop.min() + random.nextInt(drop.max() - drop.min() + 1);
		Cell origin = new Cell(x, y, z);
		if (!drop.place()) return new Vein(origin, drop.block(), false, amount, List.of(), 0);
		Set<Cell> seen = new HashSet<>();
		seen.add(origin);
		List<Cell> frontier = new ArrayList<>(32);
		expand(seen, frontier, origin);
		List<Cell> cells = new ArrayList<>(amount);
		int skipped = 0;
		for (int drawn = 0; (growth == Growth.OREY ? cells.size() : drawn) < amount && !frontier.isEmpty();) {
			Cell cell = frontier.remove(random.nextInt(frontier.size()));
			boolean free = rock.natural(cell.x(), cell.y(), cell.z());
			if (!free) skipped++;
			if (!free && growth == Growth.OREY) continue;
			drawn++;
			if (free) cells.add(cell);
			expand(seen, frontier, cell);
		}
		return new Vein(origin, drop.block(), true, amount, List.copyOf(cells), skipped);
	}

	private static void expand(Set<Cell> seen, List<Cell> frontier, Cell from) {
		for (int[] face : FACES) {
			Cell next = new Cell(from.x() + face[0], from.y() + face[1], from.z() + face[2]);
			if (seen.add(next)) frontier.add(next);
		}
	}
}
