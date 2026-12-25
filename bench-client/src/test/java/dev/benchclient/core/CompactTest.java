package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CompactTest {
	private static final String COAL = "minecraft:coal";
	private static final String IRON = "minecraft:raw_iron";

	/** Una mesa que responde como el servidor: el resultado tarda unos ticks. */
	private static final class Fake implements Compact.Table {
		final Map<String, Integer> items = new LinkedHashMap<>();
		final List<Integer> actions = new ArrayList<>();
		final List<String> placed = new ArrayList<>();
		/** Bloques que caben en una colocación. */
		int batch = 64;
		boolean present = true;
		boolean opens = true;
		boolean known = true;
		/** El servidor muestra el resultado / hace caso al clic. */
		boolean answers = true;
		boolean accepts = true;
		boolean window;
		String grid;
		int closes;
		int tick;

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
		public int count(String material) {
			return items.getOrDefault(material, 0);
		}

		@Override
		public boolean place(String material) {
			if (!known && material.equals(COAL)) return false;
			actions.add(tick);
			placed.add(material);
			grid = material;
			return true;
		}

		@Override
		public boolean result(String block) {
			return answers && grid != null && block.equals(Compact.BLOCKS.get(grid));
		}

		@Override
		public void take() {
			actions.add(tick);
			if (accepts) items.merge(grid, -9 * Math.min(batch, count(grid) / 9), Integer::sum);
			grid = null;
		}

		@Override
		public void close() {
			window = false;
			closes++;
		}

		Compact run() {
			Compact compact = new Compact(this);
			while (!compact.tick()) assertTrue(++tick < 2_000, "no termina");
			assertTrue(!window, "quedó abierta");
			return compact;
		}
	}

	@Test
	void soloLoQueSeDeshaceYDeNueveEnNueve() {
		assertEquals(8, Compact.BLOCKS.size());
		assertEquals("minecraft:lapis_block", Compact.BLOCKS.get("minecraft:lapis_lazuli"));
		assertEquals("minecraft:raw_gold_block", Compact.BLOCKS.get("minecraft:raw_gold"));
		assertEquals(List.of(COAL, IRON), Compact.ready(Map.of(IRON, 9, COAL, 100, "minecraft:diamond", 8, "minecraft:quartz", 64)));
		assertEquals(List.of(), Compact.ready(Map.of()));
	}

	@Test
	void repiteMientrasQuedenNueveYNoPulsaMasRapidoQueCadaTresTicks() {
		Fake table = new Fake();
		table.batch = 5;
		table.items.put(COAL, 100);
		table.items.put(IRON, 9);
		Compact compact = table.run();
		assertNull(compact.failure());
		assertEquals(1, table.count(COAL));
		assertEquals(0, table.count(IRON));
		assertEquals(108, compact.compacted());
		assertEquals(List.of(COAL, IRON, COAL, COAL), table.placed);
		for (int i = 1; i < table.actions.size(); i++) assertTrue(table.actions.get(i) - table.actions.get(i - 1) >= Transfer.CLICK_TICKS);
	}

	@Test
	void sinRecetaSeSigueConLosDemas() {
		Fake table = new Fake();
		table.known = false;
		table.items.put(COAL, 20);
		table.items.put(IRON, 10);
		Compact compact = table.run();
		assertNull(compact.failure());
		assertEquals(Set.of(COAL), compact.unknown());
		assertEquals(20, table.count(COAL));
		assertEquals(9, compact.compacted());
	}

	@Test
	void losFallosCierranLaVentanaYDejanElMotivoSinLanzar() {
		Fake missing = new Fake();
		missing.present = false;
		Fake silent = new Fake();
		silent.opens = false;
		Fake blank = new Fake();
		blank.answers = false;
		Fake refused = new Fake();
		refused.accepts = false;
		for (Fake table : List.of(missing, silent, blank, refused)) {
			table.items.put(COAL, 20);
			Compact compact = table.run();
			assertTrue(compact.failure() != null);
			assertEquals(0, compact.compacted());
			assertEquals(20, table.count(COAL));
			assertTrue(table.closes > 0);
			// Sin reintentos dentro de la visita.
			assertTrue(table.placed.size() <= 1);
		}
	}

	@Test
	void siLaVentanaSeCierraSolaSeAbandona() {
		Fake table = new Fake();
		table.items.put(COAL, 20);
		Compact compact = new Compact(table);
		while (table.placed.isEmpty()) compact.tick();
		table.window = false;
		assertTrue(compact.tick());
		assertEquals("la ventana se cerró sola", compact.failure());
	}
}
