package dev.benchclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.sim.batch.MapResult;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FullSimTest {
	/** Con la configuración por defecto: depósito, lava, mochilas, comida, compactado y cuarto seguro. */
	@Test
	void fullCycleFinishesAndRepeatsExactly() {
		MapResult first = new FullSim().run(3, Map.of(), null);
		assertEquals(first, new FullSim().run(3, Map.of(), null));
		assertMined(first);
		for (String done : new String[] {"viajes", "guardados en mochilas", "comidas"}) {
			assertTrue(first.metrics().get(done) > 0, done + " " + first.metrics());
		}
	}

	/** Con la cuota por defecto puede no sobrar piedra: con una baja, el resto va a la lava. */
	@Test
	void stoneOverTheQuotaBurns() {
		MapResult result = new FullSim().run(3, Map.of("sim.cuota", 300, "sim.cuotaCobble", 300), null);
		assertTrue(result.metrics().get("quemados") > 0, result.metrics().toString());
	}

	/** 11 y 13: el worker se clavaba contra mineral de veta. 4: se quedaba contra la puerta del cuarto. */
	@ParameterizedTest
	@ValueSource(longs = {4, 11, 13})
	void formerlyStuckSeedsFinish(long seed) {
		assertMined(new FullSim().run(seed, Map.of(), null));
	}

	/** 4 sectores de 16 × 16 × 5, todos picados. */
	private static void assertMined(MapResult result) {
		long broken = result.blocks().values().stream().mapToLong(Long::longValue).sum();
		assertTrue(broken >= 5120, "rotos " + broken);
	}
}
