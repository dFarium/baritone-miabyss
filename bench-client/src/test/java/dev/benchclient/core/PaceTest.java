package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PaceTest {
	/** 200 ticks de 49 o 51 ms son 10 s. */
	private static int allowed(double perSecond) {
		Pace pace = new Pace();
		int count = 0;
		for (int tick = 0; tick < 200; tick++) {
			if (pace.allow(perSecond, tick * 50_000_000L + tick % 2 * 1_000_000L)) count++;
		}
		return count;
	}

	@Test
	void respetaElTopeSinPerderMediaPorElTemblorDelTick() {
		assertEquals(200, allowed(20));
		assertEquals(125, allowed(12.5), 2);
		assertEquals(20, allowed(2), 1);
	}
}
