package dev.benchclient.core;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * La visita a la mesa de trabajo, un tick por llamada (docs/14-herramientas.md): junta de 9 en 9 lo que se puede
 * deshacer sin pérdida. Como en `Transfer`, los clics no se confirman: tras cada ronda se cierra y se vuelve a abrir,
 * y vale lo que mande el servidor. Nunca lanza: ante cualquier fallo cierra la ventana y deja el motivo en `failure`.
 */
public final class Compact {
	/** De cada material a su bloque. El cuarzo no está: su bloque no se puede deshacer. */
	public static final Map<String, String> BLOCKS = blocks();
	/** Cuántas unidades lleva un bloque. */
	public static final int PER_BLOCK = 9;

	public interface Table {
		/** Pide abrirla; devuelve false si no está o no se alcanza. */
		boolean open();

		boolean isOpen();

		/** Las unidades sueltas de ese material en el inventario. */
		int count(String material);

		/** Coloca la receta con todo lo que quepa; devuelve false si el libro no la conoce. */
		boolean place(String material);

		/** La casilla de resultado muestra ese bloque. */
		boolean result(String block);

		/** Recoge el resultado con mayúsculas. */
		void take();

		void close();
	}

	/** Lo que se espera a que el servidor muestre el resultado. */
	static final int RESULT_LIMIT = 40;

	private enum Phase { OPEN, WAIT, PLACE, RESULT, CONFIRM }

	private final Table table;
	private final ArrayDeque<String> pending = new ArrayDeque<>();
	/** Lo que había de cada material colocado en la ronda en curso. */
	private final Map<String, Integer> tried = new LinkedHashMap<>();
	private final Set<String> unknown = new LinkedHashSet<>();
	private Phase phase = Phase.OPEN;
	private int ticks;
	/** Ticks desde la última acción sobre la ventana. */
	private int idle;
	private String material;
	private int compacted;
	private String failure;

	public Compact(Table table) {
		this.table = table;
	}

	/** Los materiales con 9 o más, en el orden de la tabla. */
	public static List<String> ready(Map<String, Integer> counts) {
		return BLOCKS.keySet().stream().filter(material -> counts.getOrDefault(material, 0) >= PER_BLOCK).toList();
	}

	/** Unidades que el servidor ya convirtió en bloques. */
	public int compacted() {
		return compacted;
	}

	/** Materiales que se dejan sueltos porque el libro no conoce su receta. */
	public Set<String> unknown() {
		return unknown;
	}

	/** Por qué se abandonó la visita, o null. */
	public String failure() {
		return failure;
	}

	/** Devuelve true al terminar, bien o mal, con la ventana ya cerrada. */
	public boolean tick() {
		ticks++;
		idle++;
		if (phase != Phase.OPEN && phase != Phase.WAIT && !table.isOpen()) return fail("la ventana se cerró sola");
		switch (phase) {
			case OPEN -> {
				if (!table.open()) return fail("la mesa no está o no se alcanza");
				to(Phase.WAIT);
			}
			case WAIT -> {
				if (!table.isOpen()) return ticks > Transfer.OPEN_LIMIT && fail("la ventana no se abrió");
				if (ticks < Transfer.CONTENT_TICKS) return false;
				return plan();
			}
			case PLACE -> {
				if (idle < Transfer.CLICK_TICKS) return false;
				material = pending.poll();
				if (material == null) {
					to(Phase.CONFIRM);
				} else if (table.count(material) >= PER_BLOCK) {
					int before = table.count(material);
					if (table.place(material)) {
						tried.put(material, before);
						idle = 0;
						to(Phase.RESULT);
					} else {
						unknown.add(material);
					}
				}
			}
			case RESULT -> {
				if (idle < Transfer.CLICK_TICKS) return false;
				if (!table.result(BLOCKS.get(material))) return ticks > RESULT_LIMIT && fail("no apareció " + BLOCKS.get(material));
				table.take();
				idle = 0;
				to(Phase.PLACE);
			}
			case CONFIRM -> {
				if (ticks < Transfer.CONFIRM_TICKS) return false;
				table.close();
				to(Phase.OPEN);
			}
		}
		return false;
	}

	/** Con la ventana recién abierta: comprueba la ronda anterior y prepara la siguiente. */
	private boolean plan() {
		String unmoved = null;
		for (Map.Entry<String, Integer> entry : tried.entrySet()) {
			int gone = entry.getValue() - table.count(entry.getKey());
			// Cada ronda debe avanzar: así no se repite sin fin.
			if (gone <= 0) unmoved = entry.getKey();
			else compacted += gone;
		}
		tried.clear();
		if (unmoved != null) return fail("el servidor no confirmó el bloque de " + unmoved);
		pending.clear();
		for (String name : BLOCKS.keySet()) if (!unknown.contains(name) && table.count(name) >= PER_BLOCK) pending.add(name);
		if (pending.isEmpty()) {
			table.close();
			return true;
		}
		to(Phase.PLACE);
		return false;
	}

	private boolean fail(String reason) {
		failure = reason;
		table.close();
		return true;
	}

	private void to(Phase next) {
		phase = next;
		ticks = 0;
	}

	private static Map<String, String> blocks() {
		Map<String, String> blocks = new LinkedHashMap<>();
		for (String name : List.of("coal", "raw_iron", "raw_copper", "raw_gold", "redstone", "lapis_lazuli", "diamond", "emerald")) {
			String block = name.equals("lapis_lazuli") ? "lapis" : name;
			blocks.put("minecraft:" + name, "minecraft:" + block + "_block");
		}
		return java.util.Collections.unmodifiableMap(blocks);
	}
}
