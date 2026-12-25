package dev.benchclient.core;

import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Qué cofre del depósito toca y cuáles están llenos (docs/08-deposito.md). Los cofres se numeran en el orden de la
 * configuración. Un viaje prueba cada cofre como mucho una vez; los que quedaron llenos en otro viaje, solo si los
 * demás no bastan.
 */
public final class ChestChoice {
	/** `LAVA`: la estación donde se destruye la piedra que sobra; no es un cofre. */
	public enum Category { STONE, VALUABLES, LAVA }

	private final List<Category> chests;
	private final boolean[] full;
	private final boolean[] tried;

	/** Con estación de lava, decide si la piedra va a ella antes que a los cofres. */
	private final BooleanSupplier quotaReached;

	public ChestChoice(List<Category> chests) {
		this(chests, () -> false);
	}

	public ChestChoice(List<Category> chests, BooleanSupplier quotaReached) {
		this.quotaReached = quotaReached;
		this.chests = List.copyOf(chests);
		full = new boolean[chests.size()];
		tried = new boolean[chests.size()];
	}

	/** La piedra va a los de piedra y lo demás a los de valiosos; sin ninguno de los suyos, a los otros. A la lava, solo piedra. */
	public boolean accepts(int chest, Deposit.Kind kind) {
		if (kind == Deposit.Kind.KEEP) return false;
		// Antes que la caída a «los otros»: nada que no sea piedra puede acabar destruido.
		if (chests.get(chest) == Category.LAVA) return kind == Deposit.Kind.STONE;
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

	/**
	 * El cofre al que ir con lo que queda por entregar; vacío si ya no queda ninguno por probar. Los marcados llenos van
	 * al final. La lava va antes que los cofres con la cuota llena y después si no lo está (docs/08-deposito.md).
	 */
	public OptionalInt next(Set<Deposit.Kind> pending) {
		// Sin estación la cuota no cambia nada.
		boolean burnFirst = chests.contains(Category.LAVA) && quotaReached.getAsBoolean();
		int best = -1;
		int bestRank = Integer.MAX_VALUE;
		for (int i = 0; i < chests.size(); i++) {
			int chest = i;
			if (tried[i] || pending.stream().noneMatch(kind -> accepts(chest, kind))) continue;
			int rank = (full[i] ? 2 : 0) + ((chests.get(i) == Category.LAVA) == burnFirst ? 0 : 1);
			// Los que empatan van en el orden de la configuración.
			if (rank < bestRank) {
				best = i;
				bestRank = rank;
			}
		}
		return best < 0 ? OptionalInt.empty() : OptionalInt.of(best);
	}

	/** `wasFull`: algo de lo que se le llevó no le cupo. */
	public void visited(int chest, boolean wasFull) {
		tried[chest] = true;
		full[chest] = wasFull;
	}
}
