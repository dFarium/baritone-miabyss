package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PacksTest {
	/** Guarda `loose` montones en mochilas con tantas casillas libres como diga `room`, por casilla de inventario. */
	private static final class Box implements Packs.Box {
		final Map<Integer, Integer> room = new LinkedHashMap<>();
		final List<String> failed = new ArrayList<>();
		int loose;
		/** La ventana no llega; con `carried`, el clic derecho fue uno normal. */
		boolean silent;
		boolean carried;
		boolean ignores;
		int open = -1;
		int clicks;
		int opened;

		Box(int loose, int... rooms) {
			this.loose = loose;
			for (int i = 0; i < rooms.length; i++) room.put(i, rooms[i]);
		}

		@Override
		public int next(Set<Integer> done) {
			return loose == 0 ? -1 : room.keySet().stream().filter(p -> !done.contains(p) && room.get(p) > 0).findFirst().orElse(-1);
		}

		@Override
		public boolean open(int pack) {
			assertEquals(-1, open, "no se toca una mochila con otra abierta");
			opened++;
			if (silent) carried = true;
			else open = pack;
			return true;
		}

		@Override
		public boolean isOpen() {
			return open >= 0;
		}

		@Override
		public boolean putBack(int pack) {
			boolean had = carried;
			carried = false;
			return had;
		}

		@Override
		public List<Integer> source() {
			return new ArrayList<>(Collections.nCopies(loose, 0));
		}

		@Override
		public List<Integer> movable(List<Integer> source) {
			return source.subList(0, Math.min(source.size(), room.get(open)));
		}

		@Override
		public void click(int slot) {
			clicks++;
			if (ignores) return;
			loose--;
			room.merge(open, -1, Integer::sum);
		}

		@Override
		public void close() {
			open = -1;
		}

		@Override
		public void failed(int pack, String why) {
			failed.add(pack + " " + why);
		}
	}

	private static Packs run(Box box) {
		Packs packs = new Packs(box);
		for (int i = 0; i < 5_000; i++) {
			if (packs.tick()) {
				assertFalse(box.isOpen());
				return packs;
			}
		}
		throw new AssertionError("no termina");
	}

	@Test
	void reparteEntreVariasMochilas() {
		Box box = new Box(5, 2, 27);
		Packs packs = run(box);
		assertEquals(5, packs.moved());
		assertEquals(5, box.clicks);
		assertNull(packs.failure());
		assertEquals(0, box.loose);
	}

	@Test
	void apartaLaMochilaCuyosClicsNoCuentan() {
		Box box = new Box(2, 27, 27);
		box.ignores = true;
		Packs packs = run(box);
		assertEquals(0, packs.moved());
		assertNotNull(packs.failure());
		assertEquals(2, box.failed.size());
		assertEquals(2 * 2 * Transfer.ROUNDS, box.clicks);
	}

	@Test
	void devuelveLaCajaSiLaVentanaNoLlega() {
		Box box = new Box(1, 27);
		box.silent = true;
		Packs packs = run(box);
		assertFalse(box.carried);
		assertEquals(1, box.failed.size());
		assertNotNull(packs.failure());
	}

	@Test
	void calculaSiCabeTodo() {
		List<Packs.Load> full = Collections.nCopies(Packs.SLOTS, new Packs.Load(1, 64, 64));
		List<Packs.Load> partial = new ArrayList<>(full.subList(0, 26));
		partial.add(new Packs.Load(1, 60, 64));
		assertFalse(Packs.hasRoom(full, new Packs.Load(1, 1, 64)));
		assertTrue(Packs.hasRoom(partial, new Packs.Load(1, 10, 64)));
		assertFalse(Packs.hasRoom(partial, new Packs.Load(2, 1, 64)));
		assertTrue(Packs.fitsAll(List.of(new Packs.Load(1, 4, 64)), List.of(full, partial)));
		assertFalse(Packs.fitsAll(List.of(new Packs.Load(1, 5, 64)), List.of(partial)));
		assertTrue(Packs.fitsAll(List.of(new Packs.Load(1, 5, 64), new Packs.Load(2, 64, 64)), List.of(partial, List.of())));
		assertFalse(Packs.fitsAll(List.of(new Packs.Load(2, 1, 64)), List.of()));
	}
}
