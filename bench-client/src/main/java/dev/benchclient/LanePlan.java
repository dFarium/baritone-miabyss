package dev.benchclient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;

/**
 * Orden de trabajo: pasadas de arriba abajo y, en cada una, carriles paralelos al eje Z recorridos en zigzag.
 * Los carriles se unen por un tramo corto en X.
 */
final class LanePlan {
	/** Fondo máximo del tramo que une dos carriles. */
	private static final int TURN = 3;

	/**
	 * Tramo recto. Avanza en `dir` por el eje X o Z, desde donde esté el jugador hasta `endCenter`,
	 * dejando vacía la caja. `axisCenter` es la línea por la que camina.
	 */
	record Segment(Area box, boolean alongX, int dir, double axisCenter, double endCenter) {
		/** Distancia recorrida en el sentido de avance; solo sirve para comparar. */
		double along(double x, double z) {
			return dir * (alongX ? x : z);
		}

		/** Cara del bloque que el jugador encuentra primero. */
		double nearFace(BlockPos pos) {
			int cell = alongX ? pos.getX() : pos.getZ();
			return dir > 0 ? cell : -(cell + 1);
		}
	}

	/**
	 * Una pasada: se baja por (entryX, entryZ) hasta `floorY` y se recorren los tramos. Con `sector`, al terminar se
	 * repasa esa caja, y si ya está despejada hasta `floorY` se entra caminando por el punto de entrada.
	 */
	record Slice(double entryX, double entryZ, int floorY, List<Segment> segments, Area sector) {}

	private LanePlan() {}

	/**
	 * Sectores contiguos en +Z hechos en `passes` pasadas de arriba abajo, la última con lo que sobre. Las pares van hacia +Z; las impares
	 * recorren los sectores al revés y hacia −Z, así cada una empieza donde terminó la anterior.
	 */
	static List<Slice> passes(List<Area> sectors, int width, int height, int passes) {
		List<Slice> slices = new ArrayList<>();
		for (int p = 0; p < passes; p++) {
			List<Area> layer = new ArrayList<>();
			for (Area sector : sectors) {
				int top = sector.maxY() - p * height;
				if (top < sector.minY()) throw new IllegalArgumentException("El sector no da para " + passes + " pasadas");
				int bottom = Math.max(sector.minY(), top - height + 1);
				layer.add(new Area(sector.minX(), bottom, sector.minZ(), sector.maxX(), top, sector.maxZ()));
			}
			if (p % 2 == 1) Collections.reverse(layer);
			slices.addAll(sectors(layer, width, p % 2 == 0 ? 1 : -1));
		}
		return slices;
	}

	/**
	 * Una pasada por sectores contiguos, avanzando en `forward` por Z. Cada uno se reparte en un número impar de
	 * carriles para acabar en el extremo pegado al siguiente, que empieza por el lado en que terminó este.
	 */
	private static List<Slice> sectors(List<Area> sectors, int width, int forward) {
		List<Slice> slices = new ArrayList<>();
		for (int s = 0; s < sectors.size(); s++) {
			Area sector = sectors.get(s);
			int size = sector.maxX() - sector.minX() + 1;
			int count = size / width;
			if (count % 2 == 0) throw new IllegalArgumentException("El sector de " + size + " no da un número impar de carriles");
			// El primero se abre con un pozo dentro del sector; a los demás se entra caminando desde el anterior.
			double inset = s == 0 ? TURN / 2 + 0.5 : -TURN / 2.0;
			slices.add(slice(sector, width, forward, s % 2 == 0, inset));
		}
		return slices;
	}

	/**
	 * Un sector suelto, con carriles a lo largo de Z avanzando en `forward` y ordenados en X según `leftToRight`.
	 * El punto de entrada queda dentro, junto al extremo por el que se empieza.
	 */
	static Slice single(Area sector, int width, int forward, boolean leftToRight) {
		return slice(sector, width, forward, leftToRight, TURN / 2 + 0.5);
	}

	private static Slice slice(Area sector, int width, int forward, boolean leftToRight, double inset) {
		int size = sector.maxX() - sector.minX() + 1;
		int count = Math.max(1, size / width);
		List<Area> columns = new ArrayList<>();
		for (int i = 0, x = sector.minX(); i < count; i++) {
			// Los sobrantes ensanchan los primeros carriles.
			int w = Math.min(size, width + Math.max(0, size - count * width + count - 1 - i) / count);
			columns.add(new Area(x, sector.minY(), sector.minZ(), x + w - 1, sector.maxY(), sector.maxZ()));
			x += w;
		}
		if (!leftToRight) Collections.reverse(columns);
		List<Segment> segments = new ArrayList<>();
		int dir = forward;
		int turn = TURN;
		for (int i = 0; i < count; i++) {
			Area column = columns.get(i);
			double center = (column.minX() + column.maxX() + 1) / 2.0;
			if (i > 0) {
				int z1 = dir > 0 ? column.minZ() : column.maxZ() - turn + 1;
				Area box = new Area(column.minX(), column.minY(), z1, column.maxX(), column.maxY(), z1 + turn - 1);
				segments.add(new Segment(box, true, leftToRight ? 1 : -1, z1 + turn / 2.0, (leftToRight ? 1 : -1) * center));
			}
			double end = dir > 0 ? column.maxZ() + 1 - turn / 2.0 : -(column.minZ() + turn / 2.0);
			segments.add(new Segment(column, false, dir, center, end));
			dir = -dir;
		}
		Area first = columns.getFirst();
		double entryX = Math.floor((first.minX() + first.maxX() + 1) / 2.0) + 0.5;
		double entryZ = forward > 0 ? sector.minZ() + inset : sector.maxZ() + 1 - inset;
		return new Slice(entryX, entryZ, sector.minY(), segments, sector);
	}

	static List<Slice> of(Area area, int width, int height) {
		int count = Math.ceilDiv(area.maxX() - area.minX() + 1, width);
		List<Slice> slices = new ArrayList<>();
		boolean leftToRight = true;
		int dir = 1;
		for (int top = area.maxY(); top >= area.minY(); top -= height) {
			int floor = Math.max(area.minY(), top - height + 1);
			List<Segment> segments = new ArrayList<>();
			double entryX = 0;
			double entryZ = 0;
			for (int i = 0; i < count; i++) {
				int lane = leftToRight ? i : count - 1 - i;
				int x1 = area.minX() + lane * width;
				int x2 = Math.min(area.maxX(), x1 + width - 1);
				double center = (x1 + x2 + 1) / 2.0;
				int turn = Math.min(width, TURN);
				if (i == 0) {
					// Baja en el centro de una celda: así solo la sostiene un bloque.
					entryX = Math.floor(center) + 0.5;
					entryZ = dir > 0 ? area.minZ() + turn / 2 + 0.5 : area.maxZ() - turn / 2 + 0.5;
				} else {
					// Tramo de unión, en el extremo donde terminó el carril anterior.
					int z1 = dir > 0 ? area.minZ() : area.maxZ() - turn + 1;
					Area box = new Area(x1, floor, z1, x2, top, z1 + turn - 1);
					segments.add(new Segment(box, true, leftToRight ? 1 : -1, z1 + turn / 2.0, (leftToRight ? 1 : -1) * center));
				}
				Area box = new Area(x1, floor, area.minZ(), x2, top, area.maxZ());
				double end = dir > 0 ? area.maxZ() + 1 - turn / 2.0 : -(area.minZ() + turn / 2.0);
				segments.add(new Segment(box, false, dir, center, end));
				dir = -dir;
			}
			// La pasada de abajo empieza donde terminó esta.
			leftToRight = !leftToRight;
			slices.add(new Slice(entryX, entryZ, floor, segments, null));
		}
		return slices;
	}
}
