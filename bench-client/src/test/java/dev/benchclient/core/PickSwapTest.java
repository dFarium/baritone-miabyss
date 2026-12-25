package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.core.PickChoice.Pick;
import dev.benchclient.core.PickSwap.Type;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PickSwapTest {
	private static Pick silk(int slot, double durability) {
		return new Pick(slot, true, 0, durability);
	}

	private static Pick fortune(int slot, int level, double durability) {
		return new Pick(slot, false, level, durability);
	}

	/** Un cofre que responde como el servidor: la ventana tarda y el intercambio es entero. */
	private static final class Fake implements PickSwap.Box {
		final Map<Integer, Pick> chest = new LinkedHashMap<>();
		final Map<Integer, Pick> hotbar = new LinkedHashMap<>();
		boolean present = true;
		boolean opens = true;
		boolean accepts = true;
		/** Otro se lleva ese pico justo antes del primer clic: el gastado cae en su casilla. */
		boolean raced;
		boolean window;
		int swaps;
		int closes;

		void put(Map<Integer, Pick> where, Pick pick) {
			where.put(pick.slot(), pick);
		}

		@Override
		public boolean open() {
			window = present && opens;
			return present;
		}

		@Override
		public boolean isOpen() {
			return window;
		}

		@Override
		public List<Pick> chest() {
			return List.copyOf(chest.values());
		}

		@Override
		public List<Pick> hotbar() {
			return List.copyOf(hotbar.values());
		}

		@Override
		public void swap(int chestSlot, int hotbarSlot) {
			swaps++;
			if (!accepts) return;
			Pick in = chest.get(chestSlot);
			Pick out = hotbar.remove(hotbarSlot);
			if (raced) {
				raced = false;
				chest.put(chestSlot, new Pick(chestSlot, out.silk(), out.fortune(), out.durability()));
				return;
			}
			hotbar.put(hotbarSlot, new Pick(hotbarSlot, in.silk(), in.fortune(), in.durability()));
			if (out == null) chest.remove(chestSlot);
			else chest.put(chestSlot, new Pick(chestSlot, out.silk(), out.fortune(), out.durability()));
		}

		@Override
		public void close() {
			window = false;
			closes++;
		}
	}

	private static PickSwap run(Fake box) {
		PickSwap swap = new PickSwap(box);
		for (int i = 0; i < 1000; i++) if (swap.tick()) return swap;
		throw new AssertionError("no terminó");
	}

	@Test
	void pidenRecambioConDiezPorCientoOMenosElMasGastadoPrimero() {
		List<Pick> hotbar = List.of(silk(0, 10), fortune(1, 3, 10.1), new Pick(2, false, 0, 4));
		assertEquals(List.of(2, 0), PickSwap.wanting(hotbar, PickSwap.REPLACE).stream().map(Pick::slot).toList());
		assertEquals(Set.of(Type.SILK, Type.PLAIN), PickSwap.types(hotbar, PickSwap.REPLACE));
	}

	@Test
	void sirveElDelMismoTipoPorEncimaDelUmbral() {
		List<Pick> chest = List.of(silk(0, 10), fortune(1, 1, 100), silk(2, 40), silk(3, 90), fortune(4, 3, 20), new Pick(5, false, 0, 100));
		assertEquals(3, PickSwap.spare(chest, silk(0, 8)));
		// En Fortuna manda el nivel.
		assertEquals(4, PickSwap.spare(chest, fortune(1, 3, 8)));
		assertEquals(5, PickSwap.spare(chest, new Pick(2, false, 0, 8)));
		assertEquals(-1, PickSwap.spare(List.of(silk(0, 10), fortune(1, 3, 100)), silk(0, 8)));
	}

	@Test
	void cambiaCadaGastadoYElNuevoAcabaEnSuCasilla() {
		Fake box = new Fake();
		box.put(box.hotbar, silk(0, 9));
		box.put(box.hotbar, fortune(4, 3, 8));
		box.put(box.chest, silk(7, 100));
		box.put(box.chest, fortune(8, 3, 100));
		PickSwap swap = run(box);
		assertNull(swap.failure());
		assertEquals(2, swap.swapped());
		assertEquals(2, box.swaps);
		assertEquals(silk(0, 100), box.hotbar.get(0));
		assertEquals(fortune(4, 3, 100), box.hotbar.get(4));
		assertEquals(silk(7, 9), box.chest.get(7));
		assertEquals(fortune(8, 3, 8), box.chest.get(8));
		assertTrue(!box.window);
	}

	@Test
	void enElDepositoSeCambiaTambienElQueNoLlegariaAlFinalDelSector() {
		Fake box = new Fake();
		box.put(box.hotbar, silk(0, 25));
		box.put(box.hotbar, fortune(1, 3, 26));
		box.put(box.chest, silk(3, 100));
		box.put(box.chest, fortune(4, 3, 100));
		assertEquals(1, run(box).swapped());
		assertEquals(silk(0, 100), box.hotbar.get(0));
		assertEquals(fortune(1, 3, 26), box.hotbar.get(1));
	}

	@Test
	void unRecambioFlojoSoloValeSiUrge() {
		List<Pick> chest = List.of(silk(3, 20));
		assertEquals(-1, PickSwap.spare(chest, silk(0, 15)));
		assertEquals(3, PickSwap.spare(chest, silk(0, 9)));
		// Tomado por urgencia, no se vuelve a cambiar por otro igual de flojo.
		Fake box = new Fake();
		box.put(box.hotbar, silk(0, 9));
		box.put(box.chest, silk(3, 20));
		box.put(box.chest, silk(4, 15));
		assertEquals(1, run(box).swapped());
	}

	@Test
	void sinRecambioNoTocaNada() {
		Fake box = new Fake();
		box.put(box.hotbar, silk(0, 9));
		box.put(box.chest, silk(0, 8));
		PickSwap swap = run(box);
		assertNull(swap.failure());
		assertEquals(0, box.swaps);
		assertEquals(1, box.closes);
	}

	@Test
	void sinConfirmacionSeAbandonaTrasTresClics() {
		Fake box = new Fake();
		box.accepts = false;
		box.put(box.hotbar, silk(0, 9));
		box.put(box.chest, silk(1, 100));
		PickSwap swap = run(box);
		assertNotNull(swap.failure());
		assertEquals(0, swap.swapped());
		assertEquals(3, box.swaps);
	}

	@Test
	void siOtroSeLlevaElPicoTomaElSiguienteAunqueLaCasillaQuedeVacia() {
		Fake box = new Fake();
		box.raced = true;
		box.put(box.hotbar, silk(0, 9));
		box.put(box.chest, silk(1, 100));
		box.put(box.chest, silk(2, 90));
		PickSwap swap = run(box);
		assertNull(swap.failure());
		assertEquals(1, swap.swapped());
		assertEquals(90, box.hotbar.get(0).durability());
	}

	@Test
	void sinCofreOSinVentanaDejaElMotivo() {
		Fake gone = new Fake();
		gone.present = false;
		assertNotNull(run(gone).failure());
		Fake shut = new Fake();
		shut.opens = false;
		assertNotNull(run(shut).failure());
	}
}
