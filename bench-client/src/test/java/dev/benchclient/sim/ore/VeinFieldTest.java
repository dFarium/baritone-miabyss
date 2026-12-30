package dev.benchclient.sim.ore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VeinFieldTest {
	private static final VeinField.Rock STONE = (x, y, z) -> true;

	@Test
	void sameSeedAndCellGiveSameVeinAndOtherSeedDoesNot() {
		int same = 0, veins = 0;
		for (int x = 0; x < 20_000; x++) {
			VeinField.Vein a = new VeinField(7).onBreak(x, 40, -3, STONE);
			assertEquals(a, new VeinField(7).onBreak(x, 40, -3, STONE));
			if (a == null) continue;
			veins++;
			if (a.equals(new VeinField(8).onBreak(x, 40, -3, STONE))) same++;
			assertEquals(a.rolled(), a.cells().size() + a.items());
		}
		assertTrue(veins > 450 && veins < 750, "vetas: " + veins);
		assertEquals(0, same);
	}

	@Test
	void frequencyMatchesTheTable() {
		VeinField field = new VeinField(1);
		int n = 0, coal = 0, iron = 0, gravel = 0;
		for (int x = 0; x < 200; x++)
			for (int y = 0; y < 50; y++)
				for (int z = 0; z < 100; z++, n++) {
					VeinField.Drop drop = field.dropAt(x, y, z);
					if (drop == null) continue;
					if (drop.block().endsWith("coal_ore")) coal++;
					else if (drop.block().endsWith("iron_ore")) iron++;
					else gravel++;
				}
		// Margen de 4 desviaciones típicas de la binomial.
		for (double[] c : new double[][] {{coal, 0.01}, {iron, 0.015}, {gravel, 0.005}})
			assertEquals(c[1], c[0] / n, 4 * Math.sqrt(c[1] * (1 - c[1]) / n));
	}

	/** Correlación entre el azar de dos casillas vecinas y entre semillas seguidas, con 4 desviaciones típicas. */
	@Test
	void neighboursAndConsecutiveSeedsAreNotCorrelated() {
		int n = 200_000;
		for (int[] step : new int[][] {{0, 1, 0, 0}, {0, 0, 1, 0}, {0, 0, 0, 1}, {1, 0, 0, 0}, {1, -1, 0, 0}, {0, 1, 0, -1}}) {
			double sum = 0;
			for (int i = 0; i < n; i++) {
				int x = i % 100, y = i / 100 % 20, z = i / 2000;
				double a = SplitMix.at(5, x, y, z).nextDouble() - 0.5;
				double b = SplitMix.at(5 + step[0], x + step[1], y + step[2], z + step[3]).nextDouble() - 0.5;
				sum += a * b;
			}
			assertEquals(0, sum / n * 12, 4 / Math.sqrt(n));
		}
		assertNotEquals(SplitMix.at(1, 2, 3, 4).nextLong(), SplitMix.at(1, 4, 3, 2).nextLong());
	}

	@Test
	void oreyGrowthSkipsWhatIsNotStoneAndKeepsItsSize() {
		VeinField orey = new VeinField(3);
		VeinField fixed = VeinField.of(3, Map.of("vetas.crecimiento", "FIXED_SHAPE"));
		// Solo queda piedra por encima del origen.
		VeinField.Rock half = (x, y, z) -> y > 0;
		int lostOrey = 0, lostFixed = 0;
		for (int x = 0; x < 20_000; x++) {
			VeinField.Vein a = orey.onBreak(x, 0, 0, half);
			if (a == null) continue;
			a.cells().forEach(c -> assertTrue(c.y() > 0));
			lostOrey += a.lost();
			lostFixed += fixed.onBreak(x, 0, 0, half).lost();
			assertEquals(List.of(), orey.onBreak(x, 0, 0, (i, j, k) -> false).cells());
		}
		assertEquals(0, lostOrey);
		assertTrue(lostFixed > 500);
	}
}
