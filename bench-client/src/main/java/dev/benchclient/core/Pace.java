package dev.benchclient.core;

/** Tope de bloques por segundo. A 20 o más no limita: ya hay como mucho uno por tick. */
public final class Pace {
	private Long next;

	public boolean allow(double perSecond, long now) {
		if (perSecond >= 20) return true;
		long interval = (long) (1e9 / perSecond);
		if (next != null && now - next < 0) return false;
		// Se arrastra como mucho un tick de atraso: así un tick corto no baja la media y no hay ráfagas.
		long from = next == null || now - next > 50_000_000L ? now - 50_000_000L : next;
		next = from + interval;
		return true;
	}
}
