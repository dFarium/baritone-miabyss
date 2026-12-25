package dev.benchclient.core;

import java.util.OptionalDouble;

/**
 * Con qué inclinación tirar un objeto para que caiga en una casilla de lava. Repite la física de vanilla 26.3:
 * `LivingEntity.createItemStackToDrop` (sale a la altura de los ojos menos 0,3, a 0,3 por tick en la mirada más 0,1
 * hacia arriba, con ruido de hasta 0,02 en horizontal y 0,1 en vertical) e `ItemEntity.tick` (gravedad 0,04, movimiento
 * con colisión por ejes y rozamiento 0,98; en el suelo, además el del bloque).
 */
public final class Toss {
	public interface World {
		/** La caja choca con algún bloque. Tocar una cara no es chocar. */
		boolean collides(double minX, double minY, double minZ, double maxX, double maxY, double maxZ);

		boolean lava(int x, int y, int z);

		/** El de un bloque corriente. */
		default double friction(int x, int y, int z) {
			return 0.6;
		}
	}

	private static final int LIMIT = 60;
	/** Media caja y alto del objeto. */
	private static final double HALF = 0.125;
	private static final double SIZE = 0.25;
	/** Alto de una fuente de lava. */
	private static final double LAVA_HEIGHT = 8.0 / 9;
	private static final int MAX_TICKS = 100;
	/** Sin ruido y en los extremos: radio horizontal, su ángulo y el ruido vertical. */
	private static final double[][] SPREAD = {{0, 0}, {0.02, 0}, {0.02, Math.PI / 2}, {0.02, Math.PI}, {0.02, -Math.PI / 2}};
	private static final double[] LIFT = {-0.1, 0, 0.1};

	private Toss() {}

	/** El giro (yaw de Minecraft, en grados) que mira desde x, z al centro de la casilla. */
	public static float yaw(double x, double z, int cellX, int cellZ) {
		return (float) Math.toDegrees(Math.atan2(-(cellX + 0.5 - x), cellZ + 0.5 - z));
	}

	/**
	 * La inclinación (pitch de Minecraft: negativa hacia arriba) desde los pies en x, z y los ojos a `eyeY`: el centro
	 * del intervalo más ancho entre -60° y 60° en el que el objeto cae en la casilla con cualquier ruido. Vacía si no
	 * hay ninguna.
	 */
	public static OptionalDouble pitch(World world, double x, double eyeY, double z, int cellX, int cellY, int cellZ) {
		float yaw = yaw(x, z, cellX, cellZ);
		int bestFrom = 0;
		int bestLength = 0;
		int length = 0;
		for (int pitch = -LIMIT; pitch <= LIMIT; pitch++) {
			length = always(world, x, eyeY, z, yaw, pitch, cellX, cellY, cellZ) ? length + 1 : 0;
			if (length > bestLength) {
				bestLength = length;
				bestFrom = pitch - length + 1;
			}
		}
		return bestLength == 0 ? OptionalDouble.empty() : OptionalDouble.of(bestFrom + (bestLength - 1) / 2.0);
	}

	private static boolean always(World world, double x, double eyeY, double z, float yaw, float pitch, int cellX, int cellY, int cellZ) {
		for (double[] side : SPREAD) {
			for (double lift : LIFT) {
				if (!lands(world, x, eyeY, z, yaw, pitch, side[0] * Math.cos(side[1]), lift, side[0] * Math.sin(side[1]), cellX, cellY, cellZ)) return false;
			}
		}
		return true;
	}

	/** Un lanzamiento con ese ruido: la primera lava que toca es la de la casilla. */
	static boolean lands(World world, double x, double eyeY, double z, float yaw, float pitch,
			double noiseX, double noiseY, double noiseZ, int cellX, int cellY, int cellZ) {
		double turn = Math.toRadians(yaw);
		double tilt = Math.toRadians(pitch);
		double[] at = {x, eyeY - 0.3, z};
		double[] v = {
			-Math.sin(turn) * Math.cos(tilt) * 0.3 + noiseX,
			-Math.sin(tilt) * 0.3 + 0.1 + noiseY,
			Math.cos(turn) * Math.cos(tilt) * 0.3 + noiseZ,
		};
		for (int tick = 0; tick < MAX_TICKS; tick++) {
			v[1] -= 0.04;
			boolean ground = false;
			// Primero Y; después el eje horizontal que más avanza.
			int first = Math.abs(v[0]) < Math.abs(v[2]) ? 2 : 0;
			for (int axis : new int[] {1, first, 2 - first}) {
				double moved = move(world, at, axis, v[axis]);
				if (moved != v[axis]) {
					if (axis == 1 && v[1] < 0) ground = true;
					v[axis] = 0;
				}
			}
			int touched = lavaTouched(world, at, cellX, cellY, cellZ);
			if (touched != 0) return touched > 0;
			double drag = ground ? 0.98 * world.friction(floor(at[0]), floor(at[1] - 0.5), floor(at[2])) : 0.98;
			v[0] *= drag;
			v[1] *= 0.98;
			v[2] *= drag;
			if (ground && Math.abs(v[0]) + Math.abs(v[2]) < 1e-3 || at[1] < cellY - 3) return false;
		}
		return false;
	}

	/** Mueve la caja por un eje hasta donde pueda y devuelve lo avanzado. */
	private static double move(World world, double[] at, int axis, double delta) {
		double free = delta;
		if (collides(world, at, axis, delta)) {
			// El barrido choca: se busca cuánto cabe.
			double low = 0;
			double high = 1;
			for (int i = 0; i < 20; i++) {
				double middle = (low + high) / 2;
				if (collides(world, at, axis, delta * middle)) high = middle;
				else low = middle;
			}
			free = delta * low;
		}
		at[axis] += free;
		return free;
	}

	/** El volumen que barre la caja al avanzar `delta` por un eje. */
	private static boolean collides(World world, double[] at, int axis, double delta) {
		double[] min = {at[0] - HALF, at[1], at[2] - HALF};
		double[] max = {at[0] + HALF, at[1] + SIZE, at[2] + HALF};
		min[axis] += Math.min(0, delta);
		max[axis] += Math.max(0, delta);
		return world.collides(min[0], min[1], min[2], max[0], max[1], max[2]);
	}

	/** 1: está en la lava pedida; -1: en otra; 0: en ninguna. */
	private static int lavaTouched(World world, double[] at, int cellX, int cellY, int cellZ) {
		int found = 0;
		for (int x = floor(at[0] - HALF + 0.001); x <= floor(at[0] + HALF - 0.001); x++) {
			for (int y = floor(at[1] + 0.001); y <= floor(at[1] + SIZE - 0.001); y++) {
				for (int z = floor(at[2] - HALF + 0.001); z <= floor(at[2] + HALF - 0.001); z++) {
					if (!world.lava(x, y, z) || at[1] + 0.001 >= y + LAVA_HEIGHT) continue;
					if (x == cellX && y == cellY && z == cellZ) return 1;
					found = -1;
				}
			}
		}
		return found;
	}

	private static int floor(double value) {
		return (int) Math.floor(value);
	}
}
