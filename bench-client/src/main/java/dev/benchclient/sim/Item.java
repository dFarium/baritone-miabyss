package dev.benchclient.sim;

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

	/** Devuelve true si el objeto puede fusionarse en este tick. */
	public boolean tick(BlockWorld world) {
		ticks++;
		if (delay > 0) delay--;
		double fromX = x, fromY = y, fromZ = z;
		vy -= GRAVITY;
		// Posado y quieto, solo se mueve uno de cada cuatro ticks.
		if (!onGround || vx * vx + vz * vz > 1.0E-5F || (ticks + id) % 4 == 0) {
			double[] moved = Physics.collide(world, box(), vx, vy, vz, onGround, 0);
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
