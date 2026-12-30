package dev.benchclient.core;

import java.util.List;

/** Con qué pico se rompe cada bloque (docs/14-herramientas.md, «Dos picos»). */
public final class PickChoice {
	/** `fortune`: nivel, o 0 sin Fortuna. `durability`: porcentaje que le queda; 100 si no se gasta. */
	public record Pick(int slot, boolean silk, int fortune, double durability) {
		public Pick(int slot, boolean silk, int fortune) {
			this(slot, silk, fortune, 100);
		}

		/** Gastado del todo a efectos del worker: no se vuelve a usar, así nunca se rompe. */
		public boolean worn() {
			return durability <= UNUSABLE;
		}
	}

	/** Con este porcentaje o menos un pico ya no se usa. */
	public static final double UNUSABLE = 5;
	/** No hay ningún pico. */
	public static final int NONE = -1;
	/** Hay picos, pero todos gastados. */
	public static final int WORN = -2;

	private PickChoice() {}

	/**
	 * La casilla de la barra que hay que tener en la mano; negativa (`NONE` o `WORN`) si no hay con qué picar, y entonces
	 * no se rompe nada. Con uno solo también se elige: si no estuviera en la mano se picaría a mano. A igualdad, la ya
	 * seleccionada, para no cambiar sin necesidad.
	 */
	public static int choose(List<Pick> picks, int selected, boolean ore, boolean wantStone) {
		int best = picks.isEmpty() ? NONE : WORN;
		int bestScore = -1;
		for (Pick pick : picks) {
			if (pick.worn()) continue;
			// En el mineral, Toque de seda lo último y, entre los demás, la mayor Fortuna.
			int score = ore ? (pick.silk() ? 0 : 1 + pick.fortune()) : pick.silk() == wantStone ? 1 : 0;
			if (score > bestScore || score == bestScore && pick.slot() == selected) {
				best = pick.slot();
				bestScore = score;
			}
		}
		if (Decisions.on()) note(picks, selected, ore, wantStone, best);
		return best;
	}

	private static void note(List<Pick> picks, int selected, boolean ore, boolean wantStone, int best) {
		Decisions.Builder decision = Decisions.of("pico", "tipo-segun-bloque@1").en("mineral", ore).en("quierePiedra", wantStone)
			.en("enMano", selected);
		for (int i = 0; i < picks.size(); i++) {
			Pick pick = picks.get(i);
			int score = ore ? (pick.silk() ? 0 : 1 + pick.fortune()) : pick.silk() == wantStone ? 1 : 0;
			Decisions.Candidate candidate = decision.candidate().id("casilla", pick.slot()).id("seda", pick.silk())
				.id("fortuna", pick.fortune()).with("durabilidad", pick.durability()).score(-score, pick.slot() == selected ? 0 : 1, i);
			if (pick.worn()) candidate.discard("gastado");
			if (pick.slot() == best) decision.chose(candidate);
		}
		if (best < 0) decision.none(best == WORN ? "todos gastados" : "sin picos");
		decision.commit();
	}

	/** Queda algún pico con el que picar. */
	public static boolean usable(List<Pick> picks) {
		return picks.stream().anyMatch(pick -> !pick.worn());
	}
}
