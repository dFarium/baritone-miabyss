package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BurnTest {
	private static final class Fake implements Burn.Station {
		final Map<Integer, Integer> stone = new LinkedHashMap<>();
		/** Casillas que figuran como sobrantes pero ya tienen otra cosa. */
		final List<Integer> other = new ArrayList<>();
		final List<Integer> clicks = new ArrayList<>();
		final List<Integer> clickTicks = new ArrayList<>();
		boolean usable = true;
		boolean steady = true;
		boolean rejected;
		int aims;
		int tick;

		@Override
		public boolean still() {
			return true;
		}

		@Override
		public boolean aim() {
			aims++;
			steady = true;
			return usable;
		}

		@Override
		public boolean steady() {
			return steady;
		}

		@Override
		public List<Integer> surplus() {
			List<Integer> slots = new ArrayList<>(other);
			slots.addAll(stone.keySet());
			return rejected || !stone.isEmpty() ? slots : List.of();
		}

		@Override
		public boolean stone(int slot) {
			return stone.containsKey(slot);
		}

		@Override
		public int stoneCount() {
			return stone.values().stream().mapToInt(Integer::intValue).sum();
		}

		@Override
		public void toss(int slot) {
			clicks.add(slot);
			clickTicks.add(tick);
			if (!rejected) stone.remove(slot);
		}
	}

	private static boolean run(Burn burn, Fake fake, int limit) {
		while (fake.tick++ < limit) if (burn.tick()) return true;
		return false;
	}

	@Test
	void tiraUnMontonCadaTresTicksYSoloPiedra() {
		Fake fake = new Fake();
		fake.stone.put(3, 64);
		fake.stone.put(10, 20);
		fake.other.add(5);
		Burn burn = new Burn(fake);
		assertTrue(run(burn, fake, 200));
		assertEquals(List.of(3, 10), fake.clicks);
		assertEquals(Transfer.CLICK_TICKS, fake.clickTicks.get(1) - fake.clickTicks.get(0));
		assertEquals(84, burn.burned());
		assertEquals(false, burn.unavailable());
	}

	@Test
	void sinTiroPosibleNoTiraNada() {
		Fake fake = new Fake();
		fake.stone.put(3, 64);
		fake.usable = false;
		Burn burn = new Burn(fake);
		assertTrue(run(burn, fake, 10));
		assertTrue(burn.unavailable());
		assertTrue(fake.clicks.isEmpty());
	}

	@Test
	void siAlgoCambiaAMitadVuelveAApuntarAntesDeSeguir() {
		Fake fake = new Fake();
		fake.stone.put(3, 64);
		fake.stone.put(4, 64);
		Burn burn = new Burn(fake);
		while (fake.clicks.isEmpty()) {
			fake.tick++;
			burn.tick();
		}
		fake.steady = false;
		fake.usable = false;
		assertTrue(run(burn, fake, 200));
		assertEquals(2, fake.aims);
		assertEquals(List.of(3), fake.clicks);
		assertTrue(burn.unavailable());
	}

	@Test
	void loQueElServidorNoConfirmaSeReintentaTresVecesYFalla() {
		Fake fake = new Fake();
		fake.stone.put(3, 64);
		fake.rejected = true;
		Burn burn = new Burn(fake);
		assertThrows(IllegalStateException.class, () -> run(burn, fake, 500));
		assertEquals(Transfer.ROUNDS, fake.clicks.size());
	}
}
