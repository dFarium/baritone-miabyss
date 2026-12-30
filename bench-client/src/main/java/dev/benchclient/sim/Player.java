package dev.benchclient.sim;

/**
 * El jugador en tierra y aire, sin agacharse ni fluidos (docs/22, «Movimiento»). Cada `tick` sigue el orden del cliente:
 * correr, salto, aceleración, choque y, al final, gravedad y roce.
 */
public final class Player {
	public static final double HALF_WIDTH = (double) 0.6F / 2;
	public static final double HEIGHT = 1.8F;
	private static final float STEP = 0.6F;
	private static final double GRAVITY = 0.08;
	private static final float JUMP = 0.42F;
	private static final float BLOCK_FRICTION = 0.6F;
	private static final float AIR_DRAG = 0.91F;
	private static final float VERTICAL_DRAG = 0.98F;
	private static final float WALK_SPEED = (float) (double) 0.1F;
	private static final float SPRINT_SPEED = (float) ((double) 0.1F * (1 + (double) 0.3F));
	/** Ticks para que dos toques de «adelante» cuenten como correr. */
	private static final int SPRINT_WINDOW = 7;

	private final BlockWorld world;
	public double x, y, z;
	public double vx, vy, vz;
	public boolean onGround;
	public boolean horizontalCollision;
	public boolean minorCollision;
	public boolean sprinting;
	/** Con 6 o menos de comida no se puede correr. */
	public int food = 20;
	private int sprintTrigger;
	private int jumpDelay;
	private boolean hadForward;

	public Player(BlockWorld world) {
		this.world = world;
	}

	/** Pone el estado visible; lo que no se ve (ventana de doble toque, espera del salto) sigue como estaba. */
	public void reset(double px, double py, double pz, double dx, double dy, double dz, boolean ground, boolean sprint, boolean collided) {
		x = px;
		y = py;
		z = pz;
		vx = dx;
		vy = dy;
		vz = dz;
		onGround = ground;
		sprinting = sprint;
		horizontalCollision = collided;
		if (!collided) minorCollision = false;
	}

	/** Para arrancar a mitad de una grabación: si «adelante» ya estaba pulsado. */
	public void hadForward(boolean value) {
		hadForward = value;
	}

	public Box box() {
		return new Box(x - HALF_WIDTH, y, z - HALF_WIDTH, x + HALF_WIDTH, y + HEIGHT, z + HALF_WIDTH);
	}

	/** Otro jugador, con los pies en ese punto, lo aparta si se tocan. Va después de moverse, como en el juego. */
	public void pushedBy(double ox, double oy, double oz) {
		double dx = x - ox, dz = z - oz;
		double width = 2 * HALF_WIDTH;
		if (Math.abs(dx) >= width || Math.abs(dz) >= width || Math.abs(y - oy) >= HEIGHT) return;
		// `Entity.push` divide por la raíz de la distancia mayor de los dos ejes, no por la distancia.
		double far = Math.max(Math.abs(dx), Math.abs(dz));
		if (far < 0.009999999776482582) return;
		double root = Math.sqrt(far);
		double force = 0.05000000074505806 * Math.min(1 / root, 1) / root;
		vx += dx * force;
		vz += dz * force;
	}

	public void tick(Keys keys, float yaw) {
		if (sprintTrigger > 0) sprintTrigger--;
		float forward = keys.forwardImpulse();
		float left = keys.leftImpulse();
		float length = (float) Math.sqrt(left * left + forward * forward);
		if (length > 0) {
			forward /= length;
			left /= length;
		}
		unstick();

		if (keys.back()) sprintTrigger = 0;
		boolean canSprint = food > 6;
		if (!sprinting && forward > 1e-5F && canSprint) {
			if (!hadForward) {
				if (sprintTrigger > 0) sprinting = true;
				else sprintTrigger = SPRINT_WINDOW;
			}
			if (keys.sprint()) sprinting = true;
		}
		if (sprinting && (!canSprint || !(forward > 1e-5F) || horizontalCollision && !minorCollision)) sprinting = false;
		hadForward = forward > 1e-5F;

		if (jumpDelay > 0) jumpDelay--;
		if (vx * vx + vz * vz < 9.0E-6) {
			vx = 0;
			vz = 0;
		}
		if (Math.abs(vy) < 0.003) vy = 0;

		// Las teclas, atenuadas y llevadas al cuadrado: en diagonal se avanza igual que en recto.
		if (left != 0 || forward != 0) {
			left *= 0.98F;
			forward *= 0.98F;
			float size = (float) Math.sqrt(left * left + forward * forward);
			float ax = Math.abs(left / size), ay = Math.abs(forward / size);
			float tan = ay > ax ? ax / ay : ay / ax;
			float modified = Math.min(size * (float) Math.sqrt(1 + tan * tan), 1);
			left = left / size * modified;
			forward = forward / size * modified;
		}

		if (keys.jump()) {
			if (onGround && jumpDelay == 0) {
				vy = Math.max(JUMP, vy);
				if (sprinting) {
					float angle = yaw * (float) (Math.PI / 180.0);
					vx += -Physics.sin(angle) * 0.2;
					vz += Physics.cos(angle) * 0.2;
				}
				jumpDelay = 10;
			}
		} else {
			jumpDelay = 0;
		}

		boolean grounded = onGround;
		// El juego lee la velocidad de andar en el momento: vale el estado de correr de este mismo tick.
		float acceleration = grounded ? sprinting ? SPRINT_SPEED : WALK_SPEED : sprinting ? 0.025999999F : 0.02F;
		accelerate(left, forward, acceleration, yaw);
		move(left, forward, yaw);
		float friction = (grounded ? BLOCK_FRICTION : 1.0F) * AIR_DRAG;
		vy = (vy - GRAVITY) * VERTICAL_DRAG;
		vx *= friction;
		vz *= friction;
	}

	private void accelerate(float left, float forward, float acceleration, float yaw) {
		double sx = left, sz = forward;
		double squared = sx * sx + sz * sz;
		if (squared < 1.0E-7) return;
		if (squared > 1) {
			double length = Math.sqrt(squared);
			sx /= length;
			sz /= length;
		}
		sx *= acceleration;
		sz *= acceleration;
		float sin = Physics.sin(yaw * (float) (Math.PI / 180.0));
		float cos = Physics.cos(yaw * (float) (Math.PI / 180.0));
		vx += sx * cos - sz * sin;
		vz += sz * cos + sx * sin;
	}

	private void move(float left, float forward, float yaw) {
		double[] moved = Physics.collide(world, box(), vx, vy, vz, onGround, STEP);
		double wanted = vx * vx + vy * vy + vz * vz;
		double got = moved[0] * moved[0] + moved[1] * moved[1] + moved[2] * moved[2];
		if (got > 1.0E-7 || wanted - got < 1.0E-7) {
			x += moved[0];
			y += moved[1];
			z += moved[2];
		}
		boolean blockedX = !(Math.abs(moved[0] - vx) < 1.0E-5F);
		boolean blockedZ = !(Math.abs(moved[2] - vz) < 1.0E-5F);
		horizontalCollision = blockedX || blockedZ;
		boolean blockedY = vy != moved[1];
		onGround = blockedY && vy < 0;
		minorCollision = horizontalCollision && glancing(left, forward, yaw, moved);
		if (blockedX) vx = 0;
		if (blockedZ) vz = 0;
		if (blockedY) vy = 0;
	}

	/** Rozar una pared casi en paralelo no corta la carrera. */
	private static boolean glancing(float left, float forward, float yaw, double[] moved) {
		float angle = yaw * (float) (Math.PI / 180.0);
		double sin = Physics.sin(angle), cos = Physics.cos(angle);
		double ax = left * cos - forward * sin, az = forward * cos + left * sin;
		double wanted = ax * ax + az * az, got = moved[0] * moved[0] + moved[2] * moved[2];
		if (wanted < 1.0E-5F || got < 1.0E-5F) return false;
		return Math.acos((ax * moved[0] + az * moved[2]) / Math.sqrt(wanted * got)) < 0.13962634F;
	}

	/** Metido en un bloque macizo, el juego empuja hacia el hueco más cercano. */
	private void unstick() {
		double reach = 0.6F * 0.35;
		push(x - reach, z + reach);
		push(x - reach, z - reach);
		push(x + reach, z - reach);
		push(x + reach, z + reach);
	}

	private void push(double px, double pz) {
		int bx = BlockWorld.floor(px), bz = BlockWorld.floor(pz);
		if (!suffocates(bx, bz)) return;
		double dx = px - bx, dz = pz - bz;
		int[][] sides = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
		int[] best = null;
		double closest = Double.MAX_VALUE;
		for (int[] side : sides) {
			double along = side[0] != 0 ? dx : dz;
			double distance = side[0] + side[1] > 0 ? 1 - along : along;
			if (distance < closest && !suffocates(bx + side[0], bz + side[1])) {
				closest = distance;
				best = side;
			}
		}
		if (best == null) return;
		if (best[0] != 0) vx = 0.1 * best[0];
		else vz = 0.1 * best[1];
	}

	private boolean suffocates(int bx, int bz) {
		Box box = box();
		for (int by = BlockWorld.floor(box.minY() + 1e-7); by <= BlockWorld.floor(box.maxY() - 1e-7); by++) {
			if (world.full(bx, by, bz)) return true;
		}
		return false;
	}
}
