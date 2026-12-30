package dev.benchclient.simgame.body;

import java.util.SplittableRandom;

/**
 * El objeto que sale al pulsar soltar: a la altura de los ojos menos 0,3, hacia donde se mira y con un poco de azar, y
 * no se puede recoger en 40 ticks. El azar sale de la semilla.
 */
public final class Thrown {
	public static final int PICKUP_DELAY = 40;
	private static final double EYE = 1.62;

	public record Start(double x, double y, double z, double vx, double vy, double vz, int delay) {
	}

	private final SplittableRandom random;

	public Thrown(long seed) {
		random = new SplittableRandom(seed);
	}

	/** `x, y, z` son los pies del jugador; `yaw` y `pitch`, en grados. */
	public Start toss(double x, double y, double z, float yaw, float pitch) {
		double[] v = mean(yaw, pitch);
		double angle = random.nextDouble() * 2 * Math.PI;
		double spread = 0.02 * random.nextDouble();
		return new Start(x, y + EYE - 0.3F, z, v[0] + Math.cos(angle) * spread,
			v[1] + (random.nextDouble() - random.nextDouble()) * 0.1, v[2] + Math.sin(angle) * spread, PICKUP_DELAY);
	}

	/** La velocidad sin el azar. */
	public static double[] mean(float yaw, float pitch) {
		double p = Math.toRadians(pitch), h = Math.toRadians(yaw);
		return new double[] {-Math.sin(h) * Math.cos(p) * 0.3, -Math.sin(p) * 0.3 + 0.1, Math.cos(h) * Math.cos(p) * 0.3};
	}
}
