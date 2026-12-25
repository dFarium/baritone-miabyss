package dev.benchclient.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Qué montones se entregan en el depósito (docs/08-deposito.md). */
public final class Deposit {
	/** `KEEP`: herramientas, pociones y comida. `STONE` y `COBBLE`: la piedra de parchar, con una reserva entre las dos. */
	public enum Kind {
		KEEP, STONE, COBBLE, OTHER;

		/** Piedra de cualquiera de los dos tipos. */
		public boolean rock() {
			return this == STONE || this == COBBLE;
		}
	}

	public record Stack(int slot, Kind kind, int count) {}

	/** Provisional. */
	public static final int STONE_RESERVE = 64;

	private Deposit() {}

	/**
	 * Casillas a entregar. Solo se mueven montones enteros: se guardan los más grandes hasta llegar a la reserva. Con el
	 * inventario normal hay como mucho un montón a medias, así que sale exacta; con varios puede quedar algo más, nunca
	 * menos.
	 */
	public static List<Integer> toDeliver(List<Stack> stacks) {
		List<Stack> stone = new ArrayList<>(stacks.stream().filter(s -> s.kind().rock()).toList());
		stone.sort(Comparator.comparingInt(Stack::count).reversed());
		List<Stack> kept = new ArrayList<>();
		for (int sum = 0, i = 0; i < stone.size() && sum < STONE_RESERVE; i++) {
			sum += stone.get(i).count();
			kept.add(stone.get(i));
		}
		return stacks.stream().filter(s -> s.kind() != Kind.KEEP && !kept.contains(s)).map(Stack::slot).toList();
	}
}
