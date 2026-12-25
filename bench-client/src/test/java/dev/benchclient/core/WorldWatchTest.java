package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WorldWatchTest {
	private static final String WORLD = "minecraft:overworld";

	@Test
	void aSecondLoginOnTheSameConnectionIsAnotherServer() {
		WorldWatch watch = new WorldWatch();
		Object connection = new Object();
		assertFalse(watch.login(connection, WORLD, 1, false));
		// Aunque la huella coincida.
		assertTrue(watch.login(connection, WORLD, 1, false));
	}

	@Test
	void rejoiningComparesDimensionAndSeed() {
		WorldWatch watch = new WorldWatch();
		assertFalse(watch.login(new Object(), WORLD, 1, false));
		assertFalse(watch.login(new Object(), WORLD, 1, true));
		assertTrue(watch.login(new Object(), WORLD, 2, true));
		assertTrue(watch.login(new Object(), "minecraft:the_nether", 2, true));
	}

	@Test
	void joiningByHandRenewsThePrint() {
		WorldWatch watch = new WorldWatch();
		watch.login(new Object(), WORLD, 1, false);
		assertFalse(watch.login(new Object(), WORLD, 2, false));
		assertFalse(watch.login(new Object(), WORLD, 2, true));
	}
}
