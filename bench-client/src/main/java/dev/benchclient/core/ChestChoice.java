package dev.benchclient.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Predicate;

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

	/** Con estación de lava, decide si cada tipo de piedra va a ella antes que a los cofres. */
	private final Predicate<Deposit.Kind> quotaReached;
	/** Los tipos que ya se tiraron en este viaje: la estación puede volver a tocar por el otro. */
	private final Set<Deposit.Kind> burned = EnumSet.noneOf(Deposit.Kind.class);

	public ChestChoice(List<Category> chests) {
		this(chests, kind -> false);
	}

	public ChestChoice(List<Category> chests, Predicate<Deposit.Kind> quotaReached) {
		this.quotaReached = quotaReached;
		this.chests = List.copyOf(chests);
		full = new boolean[chests.size()];
		tried = new boolean[chests.size()];
	}

	/** La piedra va a los de piedra y lo demás a los de valiosos; sin ninguno de los suyos, a los otros. A la lava, solo piedra. */
	public boolean accepts(int chest, Deposit.Kind kind) {
		if (kind == Deposit.Kind.KEEP) return false;
		// Antes que la caída a «los otros»: nada que no sea piedra puede acabar destruido.
		if (chests.get(chest) == Category.LAVA) return kind.rock();
		Category own = kind.rock() ? Category.STONE : Category.VALUABLES;
		return chests.get(chest) == own || !chests.contains(own);
	}

	/** Ese tipo se tira ahora en la estación: su cuota está llena o no le queda cofre con sitio. */
	public boolean burns(Deposit.Kind kind) {
		if (!kind.rock() || !chests.contains(Category.LAVA)) return false;
		if (quotaReached.test(kind)) return true;
		for (int i = 0; i < chests.size(); i++) {
			if (chests.get(i) != Category.LAVA && accepts(i, kind) && !tried[i] && !full[i]) return false;
		}
		return true;
	}

	public void startTrip() {
		Arrays.fill(tried, false);
		burned.clear();
	}

	/** Tras esperar con todos llenos: se vuelve a empezar desde el primero. */
	public void startOver() {
		startTrip();
		Arrays.fill(full, false);
	}

	/**
	 * El cofre al que ir con lo que queda por entregar; vacío si ya no queda ninguno por probar. Los marcados llenos van
	 * al final. La lava va antes que los cofres para un tipo con la cuota llena; si no, solo cuando no queda cofre con
	 * sitio (docs/08-deposito.md).
	 */
	public OptionalInt next(Set<Deposit.Kind> pending) {
		List<Deposit.Kind> burnable = pending.stream().filter(kind -> !burned.contains(kind) && burns(kind)).toList();
		boolean burnFirst = burnable.stream().anyMatch(quotaReached);
		int best = -1;
		int bestRank = Integer.MAX_VALUE;
		for (int i = 0; i < chests.size(); i++) {
			int chest = i;
			boolean lava = chests.get(i) == Category.LAVA;
			if (tried[i] || (lava ? burnable.isEmpty() : pending.stream().noneMatch(kind -> accepts(chest, kind)))) continue;
			int rank = (full[i] ? 2 : 0) + (lava == burnFirst ? 0 : 1);
			// Los que empatan van en el orden de la configuración.
			if (rank < bestRank) {
				best = i;
				bestRank = rank;
			}
		}
		if (Decisions.on()) note(pending, burnable, burnFirst, best);
		return best < 0 ? OptionalInt.empty() : OptionalInt.of(best);
	}

	private void note(Set<Deposit.Kind> pending, List<Deposit.Kind> burnable, boolean burnFirst, int best) {
		Decisions.Builder decision = Decisions.of("cofre", "no-llenos-y-lava@1").en("pendiente", pending)
			.en("tirable", burnable).en("lavaPrimero", burnFirst);
		for (int i = 0; i < chests.size(); i++) {
			int chest = i;
			boolean lava = chests.get(i) == Category.LAVA;
			Decisions.Candidate candidate = decision.candidate().id("sitio", i).id("categoria", chests.get(i))
				.with("lleno", full[i]).score((full[i] ? 2 : 0) + (lava == burnFirst ? 0 : 1), i);
			if (tried[i]) candidate.discard("ya probado");
			else if (lava ? burnable.isEmpty() : pending.stream().noneMatch(kind -> accepts(chest, kind))) candidate.discard("nada que darle");
			if (i == best) decision.chose(candidate);
		}
		if (best < 0) decision.none("ningún cofre admite lo pendiente");
		decision.commit();
	}

	/** Para la traza: los que `next` tiene en cuenta con eso pendiente. Solo lee. */
	public List<Integer> candidates(Set<Deposit.Kind> pending) {
		boolean burnable = pending.stream().anyMatch(kind -> !burned.contains(kind) && burns(kind));
		List<Integer> found = new ArrayList<>();
		for (int i = 0; i < chests.size(); i++) {
			int chest = i;
			boolean lava = chests.get(i) == Category.LAVA;
			if (tried[i] || (lava ? !burnable : pending.stream().noneMatch(kind -> accepts(chest, kind)))) continue;
			found.add(i);
		}
		return found;
	}

	/** `wasFull`: algo de lo que se le llevó no le cupo; en la estación, no se pudo usar. */
	public void visited(int chest, boolean wasFull) {
		if (chests.get(chest) == Category.LAVA && !wasFull) {
			for (Deposit.Kind kind : Deposit.Kind.values()) if (burns(kind)) burned.add(kind);
		} else {
			tried[chest] = true;
		}
		full[chest] = wasFull;
	}
}
