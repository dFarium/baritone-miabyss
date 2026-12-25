package dev.benchclient.core;

/**
 * Hacia dónde andar en el último trecho cuando una esquina no deja pasar. Con ocho direcciones se puede empujar de
 * frente contra el canto de un bloque sin resbalar nunca: si no se avanza, primero se corrige el otro eje.
 */
public final class Unstick {
	/** Un paso menor que esto es estar parado. */
	private static final double STILL = 0.01;
	private static final int STILL_TICKS = 5;
	/** Centrado a menos de esto ya se cabe por la casilla: sobran 0,2 a cada lado. */
	private static final double ALIGNED = 0.12;
	private static final int ALIGN_TICKS = 20;

	private double lastX = Double.NaN;
	private double lastZ = Double.NaN;
	private int still;
	private int aligning;
	private boolean alongX;

	/** Un tick; devuelve {x, z} del punto al que ir ahora. */
	public double[] aim(double x, double z, double toX, double toZ) {
		boolean stopped = Math.hypot(x - lastX, z - lastZ) < STILL;
		lastX = x;
		lastZ = z;
		still = stopped ? still + 1 : 0;
		if (still >= STILL_TICKS) {
			// Atascado corrigiendo un eje: se prueba el otro.
			alongX = aligning > 0 ? !alongX : Math.abs(toX - x) < Math.abs(toZ - z);
			aligning = ALIGN_TICKS;
			still = 0;
		}
		if (aligning > 0 && (--aligning == 0 || Math.abs(alongX ? toX - x : toZ - z) < ALIGNED)) aligning = 0;
		if (aligning == 0) return new double[] {toX, toZ};
		return alongX ? new double[] {toX, z} : new double[] {x, toZ};
	}
}
