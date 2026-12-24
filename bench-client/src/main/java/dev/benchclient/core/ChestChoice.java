package dev.benchclient.core;

import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Qué cofre del depósito toca y cuáles están llenos (docs/08-deposito.md). Los cofres se numeran en el orden de la
 * configuración. Un viaje prueba cada cofre como mucho una vez; los que quedaron llenos en otro viaje, solo si los
 * demás no bastan.
 */
public final class ChestChoice {
	public enum Category { STONE, VALUABLES }

	private final List<Category> chests;
	private final boolean[] full;
	private final boolean[] tried;

	public ChestChoice(List<Category> chests) {
		this.chests = List.copyOf(chests);
		full = new boolean[chests.size()];
		tried = new boolean[chests.size()];
	}

	/** La piedra va a los de piedra y lo demás a los de valiosos; sin ninguno de los suyos, a los otros. */
	public boolean accepts(int chest, Deposit.Kind kind) {
		if (kind == Deposit.Kind.KEEP) return false;
		Category own = kind == Deposit.Kind.STONE ? Category.STONE : Category.VALUABLES;
		return chests.get(chest) == own || !chests.contains(own);
	}

	public void startTrip() {
		Arrays.fill(tried, false);
	}

	/** Tras esperar con todos llenos: se vuelve a empezar desde el primero. */
	public void startOver() {
		startTrip();
		Arrays.fill(full, false);
	}

	/** El cofre al que ir con lo que queda por entregar; vacío si ya no queda ninguno por probar. */
	public OptionalInt next(Set<Deposit.Kind> pending) {
		for (boolean marked : new boolean[] {false, true}) {
			for (int i = 0; i < chests.size(); i++) {
				int chest = i;
				if (!tried[i] && full[i] == marked && pending.stream().anyMatch(kind -> accepts(chest, kind))) return OptionalInt.of(i);
			}
		}
		return OptionalInt.empty();
	}

	/** `wasFull`: algo de lo que se le llevó no le cupo. */
	public void visited(int chest, boolean wasFull) {
		tried[chest] = true;
		full[chest] = wasFull;
	}
}
