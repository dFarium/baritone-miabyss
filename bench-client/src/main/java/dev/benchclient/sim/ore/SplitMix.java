package dev.benchclient.sim.ore;

/** SplitMix64. Una instancia por uso: no es segura entre hilos. */
public final class SplitMix {
	private static final long GOLDEN = 0x9E3779B97F4A7C15L;
	private long state;

	public SplitMix(long seed) {
		state = seed;
	}

	/** El azar propio de una casilla: cada coordenada pasa por la mezcla entera para que las vecinas no se parezcan. */
	public static SplitMix at(long seed, int x, int y, int z) {
		long h = mix(seed + GOLDEN);
		h = mix(h ^ x) + GOLDEN;
		h = mix(h ^ y) + GOLDEN;
		h = mix(h ^ z);
		return new SplitMix(h);
	}

	public static long mix(long z) {
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	public long nextLong() {
		return mix(state += GOLDEN);
	}

	/** En [0, 1). */
	public double nextDouble() {
		return (nextLong() >>> 11) * 0x1p-53;
	}

	/** En [0, bound). El sesgo es del orden de bound / 2^53: despreciable para los tamaños de aquí. */
	public int nextInt(int bound) {
		return (int) (nextDouble() * bound);
	}
}
