package dev.benchclient;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.benchclient.sim.batch.MapResult;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FullSimTest {
	@Test
	void twoWorkersFinishAndRepeatExactly() {
		MapResult first = new FullSim().run(3, Map.of(), null);
		assertEquals(first, new FullSim().run(3, Map.of(), null));
		// 4 sectores de 16 × 16 × 5, todos picados.
		long broken = first.blocks().values().stream().mapToLong(Long::longValue).sum();
		org.junit.jupiter.api.Assertions.assertTrue(broken >= 5120, "rotos " + broken);
	}
}
