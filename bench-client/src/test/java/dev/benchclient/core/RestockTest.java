package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RestockTest {
	/** Cada casilla del cofre es un montón; el servidor puede ignorar los clics. */
	private static final class Box implements Restock.Box {
		final List<Integer> chest;
		int held;
		boolean open;
		boolean ignores;
		boolean unreachable;
		int clicks;
		/** Otro se lleva ese montón justo antes del primer clic. */
		boolean raced;

		Box(int held, Integer... stacks) {
			this.held = held;
			chest = new ArrayList<>(List.of(stacks));
		}

		@Override
		public boolean open() {
			open = !unreachable;
			return open;
		}

		@Override
		public boolean isOpen() {
			return open;
		}

		@Override
		public int held() {
			return held;
		}

		@Override
		public int find() {
			for (int slot = 0; slot < chest.size(); slot++) if (chest.get(slot) > 0) return slot;
			return -1;
		}

		@Override
		public void take(int slot) {
			clicks++;
			if (ignores) return;
			if (raced) {
				raced = false;
				chest.set(slot, 0);
				return;
			}
			held += chest.set(slot, 0);
		}

		@Override
		public void close() {
			open = false;
		}
	}

	private static void run(Restock restock) {
		for (int tick = 0; tick < 1000; tick++) if (restock.tick()) return;
		throw new AssertionError("no terminó");
	}

	@Test
	void tomaDeUnoEnUnoSoloLoQueFalta() {
		Box box = new Box(1, 1, 1, 1, 1);
		Restock restock = new Restock(box, 3);
		run(restock);
		assertEquals(3, box.held);
		assertEquals(2, restock.taken());
		assertEquals(2, box.clicks);
		assertNull(restock.failure());
	}

	@Test
	void siOtroSeLlevaElMontonTomaElSiguiente() {
		Box box = new Box(0, 1, 1);
		box.raced = true;
		Restock restock = new Restock(box, 1);
		run(restock);
		assertEquals(1, restock.taken());
		assertNull(restock.failure());
		// Y si era el último, el cofre está vacío: no es un fallo.
		Box last = new Box(0, 1);
		last.raced = true;
		Restock none = new Restock(last, 1);
		run(none);
		assertEquals(0, none.taken());
		assertNull(none.failure());
	}

	@Test
	void conElCofreVacioTerminaSinFallo() {
		Box box = new Box(0, 1);
		Restock restock = new Restock(box, 3);
		run(restock);
		assertEquals(1, restock.taken());
		assertNull(restock.failure());
	}

	@Test
	void abandonaSiElServidorNoConfirmaONoSeAlcanza() {
		Box ignored = new Box(0, 1);
		ignored.ignores = true;
		Restock restock = new Restock(ignored, 3);
		run(restock);
		assertNotNull(restock.failure());
		assertEquals(3, ignored.clicks);
		Box far = new Box(0, 1);
		far.unreachable = true;
		Restock other = new Restock(far, 3);
		run(other);
		assertTrue(other.failure().contains("alcanza"));
	}
}
