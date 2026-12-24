package dev.benchclient.core;

import static dev.benchclient.core.ChestChoice.Category.STONE;
import static dev.benchclient.core.ChestChoice.Category.VALUABLES;
import static dev.benchclient.core.Deposit.Kind.OTHER;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChestChoiceTest {
	private static final Set<Deposit.Kind> ROCK = Set.of(Deposit.Kind.STONE);
	private static final Set<Deposit.Kind> BOTH = Set.of(Deposit.Kind.STONE, OTHER);

	private final ChestChoice choice = new ChestChoice(List.of(STONE, VALUABLES, STONE));

	@Test
	void cadaCosaASuCategoria() {
		assertEquals(OptionalInt.of(0), choice.next(ROCK));
		assertEquals(OptionalInt.of(1), choice.next(Set.of(OTHER)));
		assertEquals(false, choice.accepts(0, OTHER));
		assertEquals(false, choice.accepts(1, Deposit.Kind.STONE));
		assertEquals(false, choice.accepts(0, Deposit.Kind.KEEP));
	}

	@Test
	void sinCofresDeUnaCategoriaValeLaOtra() {
		ChestChoice only = new ChestChoice(List.of(STONE));
		assertEquals(true, only.accepts(0, OTHER));
		assertEquals(OptionalInt.of(0), only.next(Set.of(OTHER)));
	}

	@Test
	void unLlenoPasaAlSiguienteYCuandoNoQuedanSeAgota() {
		choice.visited(0, true);
		assertEquals(OptionalInt.of(2), choice.next(ROCK));
		choice.visited(2, true);
		assertEquals(OptionalInt.empty(), choice.next(ROCK));
		// Lo valioso sigue teniendo sitio.
		assertEquals(OptionalInt.of(1), choice.next(BOTH));
	}

	@Test
	void enElViajeSiguienteLosLlenosVanAlFinal() {
		choice.visited(0, true);
		choice.startTrip();
		assertEquals(OptionalInt.of(2), choice.next(ROCK));
		choice.visited(2, true);
		assertEquals(OptionalInt.of(0), choice.next(ROCK));
		// Alguien lo vació: deja de estar marcado.
		choice.visited(0, false);
		choice.startTrip();
		assertEquals(OptionalInt.of(0), choice.next(ROCK));
	}

	@Test
	void trasLaEsperaSeEmpiezaDesdeElPrimero() {
		choice.visited(0, true);
		choice.visited(2, true);
		choice.startOver();
		assertEquals(OptionalInt.of(0), choice.next(ROCK));
	}
}
