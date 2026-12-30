package dev.benchclient.sim;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** El choque de una caja que se mueve contra los bloques, y el escalón (docs/22, «Colisiones»). */
public final class Physics {
	private static final double EPSILON = 1e-7;
	/** La tabla de senos del juego: 65.536 entradas. */
	private static final float[] SIN = new float[65536];
	private static final double SIN_SCALE = 10430.378350470453;

	static {
		for (int i = 0; i < SIN.length; i++) SIN[i] = (float) Math.sin(i / SIN_SCALE);
	}

	private Physics() {}

	static float sin(double angle) {
		return SIN[(int) ((long) (angle * SIN_SCALE) & 65535L)];
	}

	static float cos(double angle) {
		return SIN[(int) ((long) (angle * SIN_SCALE + 16384.0) & 65535L)];
	}

	/** El movimiento que de verdad se puede hacer, con escalón si `step` > 0. */
	public static double[] collide(BlockWorld world, Box box, double x, double y, double z, boolean onGround, float step) {
		if (x == 0 && y == 0 && z == 0) return new double[] {0, 0, 0};
		List<Box> near = new ArrayList<>();
		world.collisions(box.expand(x, y, z), near);
		double[] moved = slide(box, x, y, z, near);
		boolean blockedX = x != moved[0], blockedY = y != moved[1], blockedZ = z != moved[2];
		boolean landed = blockedY && y < 0;
		if (step <= 0 || !(landed || onGround) || !(blockedX || blockedZ)) return moved;

		Box grounded = landed ? box.move(0, moved[1], 0) : box;
		Box up = grounded.expand(x, step, z);
		if (!landed) up = up.expand(0, -1e-5, 0);
		List<Box> above = new ArrayList<>();
		world.collisions(up, above);
		for (float height : heights(grounded, above, step, (float) moved[1])) {
			double[] stepped = slide(grounded, x, height, z, above);
			if (stepped[0] * stepped[0] + stepped[2] * stepped[2] > moved[0] * moved[0] + moved[2] * moved[2]) {
				stepped[1] -= box.minY() - grounded.minY();
				return stepped;
			}
		}
		return moved;
	}

	private static float[] heights(Box box, List<Box> near, float max, float skip) {
		float[] found = new float[near.size() * 2];
		int count = 0;
		for (Box each : near) {
			for (double coord : new double[] {each.minY(), each.maxY()}) {
				float height = (float) (coord - box.minY());
				if (height >= 0 && height != skip && height <= max) found[count++] = height;
			}
		}
		float[] sorted = Arrays.copyOf(found, count);
		Arrays.sort(sorted);
		return sorted;
	}

	/** Primero la vertical y después el eje horizontal en el que más se mueve. */
	private static double[] slide(Box box, double x, double y, double z, List<Box> near) {
		double[] wanted = {x, y, z};
		double[] moved = {0, 0, 0};
		int[] order = Math.abs(x) < Math.abs(z) ? new int[] {1, 2, 0} : new int[] {1, 0, 2};
		for (int axis : order) {
			if (wanted[axis] == 0) continue;
			moved[axis] = along(axis, box.move(moved[0], moved[1], moved[2]), near, wanted[axis]);
		}
		return moved;
	}

	private static double along(int axis, Box box, List<Box> near, double distance) {
		for (Box other : near) {
			if (Math.abs(distance) < EPSILON) return 0;
			if (axis != 0 && !(box.maxX() - EPSILON > other.minX() && box.minX() + EPSILON < other.maxX())) continue;
			if (axis != 1 && !(box.maxY() - EPSILON > other.minY() && box.minY() + EPSILON < other.maxY())) continue;
			if (axis != 2 && !(box.maxZ() - EPSILON > other.minZ() && box.minZ() + EPSILON < other.maxZ())) continue;
			double min = axis == 0 ? box.minX() : axis == 1 ? box.minY() : box.minZ();
			double max = axis == 0 ? box.maxX() : axis == 1 ? box.maxY() : box.maxZ();
			double otherMin = axis == 0 ? other.minX() : axis == 1 ? other.minY() : other.minZ();
			double otherMax = axis == 0 ? other.maxX() : axis == 1 ? other.maxY() : other.maxZ();
			if (distance > 0 && otherMin >= max - EPSILON) distance = Math.min(distance, otherMin - max);
			else if (distance < 0 && otherMax <= min + EPSILON) distance = Math.max(distance, otherMax - min);
		}
		return Math.abs(distance) < EPSILON ? 0 : distance;
	}
}
