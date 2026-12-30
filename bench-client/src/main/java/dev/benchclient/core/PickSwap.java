package dev.benchclient.core;

import dev.benchclient.core.PickChoice.Pick;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * La visita a un cofre `tools`, un tick por llamada (docs/14-herramientas.md, «Recambio de picos»): cambia cada pico
 * que lo pide por uno del mismo tipo con un solo clic de intercambio con la barra. El servidor lo hace entero o no lo
 * hace, así que el worker nunca queda sin pico. Como en `Transfer`, vale lo que el servidor mande al reabrir. Nunca
 * lanza: ante cualquier fallo cierra la ventana y deja el motivo en `failure`.
 */
public final class PickSwap {
	public enum Type {
		SILK, FORTUNE, PLAIN;

		public static Type of(Pick pick) {
			return pick.silk() ? SILK : pick.fortune() > 0 ? FORTUNE : PLAIN;
		}
	}

	/** Con este porcentaje o menos se pide un viaje a por recambio. */
	public static final double REPLACE = 10;
	/**
	 * Estando ya en el depósito se cambia con este porcentaje o menos: de aquí al 5 % dan unos 1.600 bloques con
	 * Irrompibilidad III, y un sector son 1.280. Así nadie se queda sin pico en un pozo del que no puede salir.
	 */
	public static final double ROUTINE = 25;

	public interface Box {
		/** Pide abrirlo; devuelve false si no está o no se alcanza. */
		boolean open();

		boolean isOpen();

		/** Los picos del cofre abierto; `slot` es la casilla de esa ventana. */
		List<Pick> chest();

		/** Los picos de la barra; `slot` va de 0 a 8. */
		List<Pick> hotbar();

		/** Intercambia la casilla del cofre con la de la barra (tecla numérica). */
		void swap(int chestSlot, int hotbarSlot);

		void close();
	}

	private enum Phase { OPEN, WAIT, SWAP, CONFIRM }

	private final Box box;
	private Phase phase = Phase.OPEN;
	private int ticks;
	/** El pico de la barra que se está cambiando, o null. */
	private Pick leaving;
	private int from;
	private int swapped;
	private int missed;
	private String failure;

	public PickSwap(Box box) {
		this.box = box;
	}

	/** Los que están en el límite o por debajo, el más gastado primero. */
	public static List<Pick> wanting(List<Pick> hotbar, double limit) {
		return hotbar.stream().filter(pick -> pick.durability() <= limit).sorted(Comparator.comparingDouble(Pick::durability)).toList();
	}

	/** Los tipos que piden recambio con ese límite. */
	public static Set<Type> types(List<Pick> hotbar, double limit) {
		Set<Type> types = EnumSet.noneOf(Type.class);
		wanting(hotbar, limit).forEach(pick -> types.add(Type.of(pick)));
		return types;
	}

	/**
	 * La casilla del cofre que sustituye a ese pico, o −1: mismo tipo y por encima del umbral, que es menor si
	 * urge; la mayor Fortuna y, a igualdad, el más entero.
	 */
	public static int spare(List<Pick> chest, Pick worn) {
		double least = worn.durability() <= REPLACE ? REPLACE : ROUTINE;
		int slot = chest.stream().filter(pick -> Type.of(pick) == Type.of(worn) && pick.durability() > least)
			.max(Comparator.comparingInt(Pick::fortune).thenComparingDouble(Pick::durability)).map(Pick::slot).orElse(-1);
		if (Decisions.on()) {
			Decisions.Builder decision = Decisions.of("pico", "recambio-mejor-fortuna@1").slot("recambio")
				.en("gastado", worn.slot()).en("tipo", Type.of(worn)).en("minimo", least);
			for (int i = 0; i < chest.size(); i++) {
				Pick pick = chest.get(i);
				// A igualdad, `max` se queda con el primero.
				Decisions.Candidate candidate = decision.candidate().id("casilla", pick.slot()).id("fortuna", pick.fortune())
					.with("durabilidad", pick.durability()).score(-pick.fortune(), -pick.durability(), i);
				if (Type.of(pick) != Type.of(worn)) candidate.discard("otro tipo");
				else if (pick.durability() <= least) candidate.discard("demasiado gastado");
				if (pick.slot() == slot) decision.chose(candidate);
			}
			if (slot < 0) decision.none("sin recambio");
			decision.commit();
		}
		return slot;
	}

	/** Cambios que el servidor ya confirmó. */
	public int swapped() {
		return swapped;
	}

	/** Por qué se abandonó la visita, o null. */
	public String failure() {
		return failure;
	}

	/** Devuelve true al terminar, bien o mal, con la ventana ya cerrada. */
	public boolean tick() {
		ticks++;
		if (phase != Phase.OPEN && phase != Phase.WAIT && !box.isOpen()) return fail("la ventana se cerró sola");
		switch (phase) {
			case OPEN -> {
				if (!box.open()) return fail("el cofre no está o no se alcanza");
				to(Phase.WAIT);
			}
			case WAIT -> {
				if (!box.isOpen()) return ticks > Transfer.OPEN_LIMIT && fail("la ventana no se abrió");
				if (ticks < Transfer.CONTENT_TICKS) return false;
				return plan();
			}
			case SWAP -> {
				if (ticks < Transfer.CLICK_TICKS) return false;
				box.swap(from, leaving.slot());
				to(Phase.CONFIRM);
			}
			case CONFIRM -> {
				if (ticks < Transfer.CONFIRM_TICKS) return false;
				box.close();
				to(Phase.OPEN);
			}
		}
		return false;
	}

	/** Con el cofre recién abierto: comprueba el cambio anterior y prepara el siguiente. */
	private boolean plan() {
		List<Pick> hotbar = box.hotbar();
		if (leaving != null) {
			if (hotbar.stream().noneMatch(pick -> pick.slot() == leaving.slot() && pick.durability() > leaving.durability())) {
				// Aunque la casilla haya quedado vacía, le sigue tocando un recambio.
				from = ++missed > RETRIES ? -1 : spare(box.chest(), leaving);
				if (from < 0) return fail("el servidor no confirmó el cambio");
				to(Phase.SWAP);
				return false;
			}
			swapped++;
			leaving = null;
		}
		List<Pick> chest = box.chest();
		for (Pick pick : wanting(hotbar, ROUTINE)) {
			from = spare(chest, pick);
			if (from < 0) continue;
			leaving = pick;
			to(Phase.SWAP);
			return false;
		}
		box.close();
		return true;
	}

	/** Clics sin efecto que se toleran: otro pudo llevarse ese pico primero. */
	private static final int RETRIES = 2;

	private boolean fail(String reason) {
		failure = reason;
		box.close();
		return true;
	}

	private void to(Phase next) {
		phase = next;
		ticks = 0;
	}
}
