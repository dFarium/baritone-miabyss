package dev.benchclient.sim;

import java.util.ArrayList;
import java.util.List;

/** Un objeto en el suelo o cayendo, con las reglas del servidor (docs/22, «Objetos»). */
public final class Item {
	public static final double WIDTH = 0.25F;
	private static final double GRAVITY = 0.04;
	private static final float DRAG = 0.98F;
	private static final float GROUND_FRICTION = 0.6F;

	public final int id;
	public final String kind;
	public final int max;
	public int count;
	public double x, y, z;
	public double vx, vy, vz;
	public boolean onGround;
	/** Ticks que faltan para poder recogerlo. */
	public int delay;
	public int age;
	private int ticks;

	public Item(int id, String kind, int count, int max, double x, double y, double z, double vx, double vy, double vz, int delay) {
		this.id = id;
		this.kind = kind;
		this.count = count;
		this.max = max;
		this.x = x;
		this.y = y;
		this.z = z;
		this.vx = vx;
		this.vy = vy;
		this.vz = vz;
		this.delay = delay;
	}

	public Box box() {
		return new Box(x - WIDTH / 2, y, z - WIDTH / 2, x + WIDTH / 2, y + WIDTH, z + WIDTH / 2);
	}

	private boolean inside(BlockWorld world) {
		Box box = box().inflate(-1.0E-7, -1.0E-7, -1.0E-7);
		List<Box> near = new ArrayList<>();
		world.collisions(box, near);
		return near.stream().anyMatch(box::intersects);
	}

	/** Como `Entity.moveTowardsClosestSpace`; el azar del empujón sale del número del objeto. */
	private void pushOut(BlockWorld world) {
		int bx = BlockWorld.floor(x), by = BlockWorld.floor(y + WIDTH / 2), bz = BlockWorld.floor(z);
		double[] in = {x - bx, y + WIDTH / 2 - by, z - bz};
		int[][] sides = {{2, -1}, {2, 1}, {0, -1}, {0, 1}, {1, 1}};
		int axis = 1, way = 1;
		double best = Double.MAX_VALUE;
		for (int[] side : sides) {
			int[] at = {bx, by, bz};
			at[side[0]] += side[1];
			double distance = side[1] > 0 ? 1 - in[side[0]] : in[side[0]];
			if (!world.full(at[0], at[1], at[2]) && distance < best) {
				best = distance;
				axis = side[0];
				way = side[1];
			}
		}
		double push = way * (0.1F + 0.2F * ((id * 0x9E3779B9 >>> 24) / 256.0F));
		vx = axis == 0 ? push : vx * 0.75;
		vy = axis == 1 ? push : vy * 0.75;
		vz = axis == 2 ? push : vz * 0.75;
	}

	/** Devuelve true si el objeto puede fusionarse en este tick. */
	public boolean tick(BlockWorld world) {
		ticks++;
		if (delay > 0) delay--;
		double fromX = x, fromY = y, fromZ = z;
		vy -= GRAVITY;
		// Metido en un bloque (lo acaban de poner encima) sale por el lado libre más cercano, sin chocar.
		boolean inside = inside(world);
		if (inside) pushOut(world);
		// Posado y quieto, solo se mueve uno de cada cuatro ticks.
		if (!onGround || vx * vx + vz * vz > 1.0E-5F || (ticks + id) % 4 == 0) {
			double[] moved = inside ? new double[] {vx, vy, vz} : Physics.collide(world, box(), vx, vy, vz, onGround, 0);
			double wanted = vx * vx + vy * vy + vz * vz;
			double got = moved[0] * moved[0] + moved[1] * moved[1] + moved[2] * moved[2];
			if (got > 1.0E-7 || wanted - got < 1.0E-7) {
				x += moved[0];
				y += moved[1];
				z += moved[2];
			}
			if (!(Math.abs(moved[0] - vx) < 1.0E-5F)) vx = 0;
			if (!(Math.abs(moved[2] - vz) < 1.0E-5F)) vz = 0;
			onGround = vy != moved[1] && vy < 0;
			if (vy != moved[1]) vy = 0;
			float friction = onGround ? DRAG * GROUND_FRICTION : DRAG;
			vx *= friction;
			vz *= friction;
			vy *= DRAG;
			if (onGround && vy < 0) vy *= -0.5;
		}
		age++;
		boolean moved = BlockWorld.floor(fromX) != BlockWorld.floor(x) || BlockWorld.floor(fromY) != BlockWorld.floor(y)
			|| BlockWorld.floor(fromZ) != BlockWorld.floor(z);
		return ticks % (moved ? 2 : 40) == 0 && count < max && age < 6000;
	}
}
