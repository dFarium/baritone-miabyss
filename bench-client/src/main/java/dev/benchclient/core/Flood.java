package dev.benchclient.core;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * Hasta dónde se llega andando: relleno por inundación que sube de uno en uno, baja hasta tres y no corta
 * esquinas. No rompe ni coloca nada.
 */
public final class Flood {
	public interface Terrain {
		boolean loaded(int x, int z);

		/** Sin colisión: el jugador cabe. */
		boolean open(int x, int y, int z);
	}

	/** `UNKNOWN`: no se vio, pero quedó mundo sin mirar. Quien pregunta supone que sí. */
	public enum Reach { YES, NO, UNKNOWN }

	/** Lo más que se cae andando sin daño que importe. */
	private static final int DROP = 3;

	private record Cell(int x, int y, int z) {}

	public static final class Result {
		private final Set<Cell> reached;
		private final boolean complete;

		private Result(Set<Cell> reached, boolean complete) {
			this.reached = reached;
			this.complete = complete;
		}

		/** `y` es la altura de los pies. */
		public Reach to(int x, int y, int z) {
			if (reached.contains(new Cell(x, y, z))) return Reach.YES;
			return complete ? Reach.NO : Reach.UNKNOWN;
		}
	}

	private Flood() {}

	/**
	 * Desde donde están los pies. La casilla de salida no se comprueba: el jugador ya está en ella, quizá asomado
	 * sobre un hueco. Con `cap` casillas, o al toparse con un chunk sin cargar, el resultado queda incompleto.
	 */
	public static Result from(int x, int y, int z, int cap, Terrain terrain) {
		ArrayDeque<Cell> queue = new ArrayDeque<>();
		Set<Cell> seen = new HashSet<>();
		boolean complete = true;
		queue.add(new Cell(x, y, z));
		seen.add(queue.getFirst());
		while (!queue.isEmpty()) {
			if (seen.size() >= cap) return new Result(seen, false);
			Cell at = queue.removeFirst();
			// Para subir hace falta aire sobre la cabeza.
			boolean headroom = terrain.open(at.x, at.y + 2, at.z);
			for (int[] side : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
				int nx = at.x + side[0];
				int nz = at.z + side[1];
				if (!terrain.loaded(nx, nz)) {
					complete = false;
					continue;
				}
				Cell next = null;
				if (standable(terrain, nx, at.y, nz)) next = new Cell(nx, at.y, nz);
				else if (headroom && standable(terrain, nx, at.y + 1, nz)) next = new Cell(nx, at.y + 1, nz);
				else if (terrain.open(nx, at.y, nz) && terrain.open(nx, at.y + 1, nz)) {
					for (int drop = 1; drop <= DROP && terrain.open(nx, at.y - drop, nz); drop++) {
						if (standable(terrain, nx, at.y - drop, nz)) {
							next = new Cell(nx, at.y - drop, nz);
							break;
						}
					}
				}
				if (next != null && seen.add(next)) queue.add(next);
			}
		}
		return new Result(seen, complete);
	}

	/** Suelo debajo y sitio para los pies y la cabeza. */
	private static boolean standable(Terrain terrain, int x, int y, int z) {
		return !terrain.open(x, y - 1, z) && terrain.open(x, y, z) && terrain.open(x, y + 1, z);
	}
}
