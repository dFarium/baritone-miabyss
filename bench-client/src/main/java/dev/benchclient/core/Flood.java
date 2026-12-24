package dev.benchclient.core;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/** Se llega andando de una casilla a otra del mismo nivel: relleno por inundación, sin cortar esquinas. */
public final class Flood {
	public interface Cells {
		/** Suelo sólido y dos huecos libres encima. */
		boolean standable(int x, int z);
	}

	private record Cell(int x, int z) {}

	private Flood() {}

	/**
	 * Solo pasa por casillas pisables de la caja (extremos incluidos). La de salida no se comprueba: el jugador ya
	 * está en ella, quizá asomado sobre un hueco.
	 */
	public static boolean reaches(int minX, int minZ, int maxX, int maxZ, int fromX, int fromZ, int toX, int toZ, Cells cells) {
		ArrayDeque<Cell> queue = new ArrayDeque<>();
		Set<Cell> seen = new HashSet<>();
		Cell goal = new Cell(toX, toZ);
		queue.add(new Cell(fromX, fromZ));
		seen.add(queue.getFirst());
		while (!queue.isEmpty()) {
			Cell at = queue.removeFirst();
			if (at.equals(goal)) return true;
			for (Cell next : new Cell[] {new Cell(at.x + 1, at.z), new Cell(at.x - 1, at.z), new Cell(at.x, at.z + 1), new Cell(at.x, at.z - 1)}) {
				if (next.x < minX || next.x > maxX || next.z < minZ || next.z > maxZ) continue;
				if (seen.add(next) && cells.standable(next.x, next.z)) queue.add(next);
			}
		}
		return false;
	}
}
