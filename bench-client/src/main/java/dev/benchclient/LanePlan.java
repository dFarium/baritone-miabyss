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
	 * Sectores contiguos en +Z, de una sola pasada. Cada uno se reparte en un número impar de carriles para acabar
	 * en el extremo pegado al siguiente, que empieza por el lado en que terminó este.
	 */
	static List<Slice> sectors(List<Area> sectors, int width, int height) {
		List<Slice> slices = new ArrayList<>();
		for (int s = 0; s < sectors.size(); s++) {
			Area sector = sectors.get(s);
			if (sector.maxY() - sector.minY() + 1 > height) throw new IllegalArgumentException("Un sector debe caber en una pasada");
			int size = sector.maxX() - sector.minX() + 1;
			int count = size / width;
			if (count % 2 == 0) throw new IllegalArgumentException("El sector de " + size + " no da un número impar de carriles");
			List<Area> columns = new ArrayList<>();
			for (int i = 0, x = sector.minX(); i < count; i++) {
				// Los sobrantes ensanchan los primeros carriles.
				int w = width + (size - count * width + count - 1 - i) / count;
				columns.add(new Area(x, sector.minY(), sector.minZ(), x + w - 1, sector.maxY(), sector.maxZ()));
				x += w;
			}
			boolean leftToRight = s % 2 == 0;
			if (!leftToRight) Collections.reverse(columns);
			List<Segment> segments = new ArrayList<>();
			int dir = 1;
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
			double entryZ = s == 0 ? sector.minZ() + turn / 2 + 0.5 : sector.minZ() - turn / 2.0;
			slices.add(new Slice(entryX, entryZ, sector.minY(), segments, sector));
		}
		return slices;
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
