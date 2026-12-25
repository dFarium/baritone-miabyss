package dev.benchclient.core;

import java.util.List;

/** Con qué pico se rompe cada bloque (docs/14-herramientas.md, «Dos picos»). */
public final class PickChoice {
	/** `fortune`: nivel, o 0 sin Fortuna. */
	public record Pick(int slot, boolean silk, int fortune) {}

	private PickChoice() {}

	/**
	 * La casilla de la barra que hay que tener en la mano, o −1 sin ningún pico. Con uno solo también se elige: si no
	 * estuviera en la mano se picaría a mano. A igualdad, la ya seleccionada, para no cambiar sin necesidad.
	 */
	public static int choose(List<Pick> picks, int selected, boolean ore, boolean wantStone) {
		int best = -1;
		int bestScore = -1;
		for (Pick pick : picks) {
			// En el mineral, Toque de seda lo último y, entre los demás, la mayor Fortuna.
			int score = ore ? (pick.silk() ? 0 : 1 + pick.fortune()) : pick.silk() == wantStone ? 1 : 0;
			if (score > bestScore || score == bestScore && pick.slot() == selected) {
				best = pick.slot();
				bestScore = score;
			}
		}
		return best;
	}
}
