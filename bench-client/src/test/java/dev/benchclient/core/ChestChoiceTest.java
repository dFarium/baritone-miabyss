package dev.benchclient.core;

import static dev.benchclient.core.ChestChoice.Category.LAVA;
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

	/** La estación en medio: el orden no depende de dónde esté en la configuración. */
	private boolean quota;
	private final ChestChoice burning = new ChestChoice(List.of(STONE, LAVA, VALUABLES, STONE), kind -> quota);

	@Test
	void sinLlenarLaCuotaLaLavaVaDespuesDeLosCofresDePiedra() {
		assertEquals(OptionalInt.of(0), burning.next(ROCK));
		burning.visited(0, true);
		assertEquals(OptionalInt.of(3), burning.next(ROCK));
		burning.visited(3, true);
		assertEquals(OptionalInt.of(1), burning.next(ROCK));
		// En el viaje siguiente, la lava antes que los marcados llenos.
		burning.startTrip();
		assertEquals(OptionalInt.of(1), burning.next(ROCK));
		burning.visited(1, false);
		assertEquals(OptionalInt.of(0), burning.next(ROCK));
	}

	@Test
	void conLaCuotaLlenaPrimeroLaLavaYSiNoSePuedeLosCofres() {
		quota = true;
		assertEquals(OptionalInt.of(1), burning.next(ROCK));
		burning.visited(1, true);
		assertEquals(OptionalInt.of(0), burning.next(ROCK));
		burning.visited(0, true);
		assertEquals(OptionalInt.of(3), burning.next(ROCK));
		burning.visited(3, true);
		assertEquals(OptionalInt.empty(), burning.next(ROCK));
		burning.startOver();
		assertEquals(OptionalInt.of(1), burning.next(ROCK));
	}

	@Test
	void conPiedraYValiososCadaUnoLlegaASuSitio() {
		assertEquals(OptionalInt.of(0), burning.next(BOTH));
		burning.visited(0, false);
		assertEquals(OptionalInt.of(2), burning.next(Set.of(OTHER)));
		quota = true;
		burning.startTrip();
		assertEquals(OptionalInt.of(1), burning.next(BOTH));
		burning.visited(1, false);
		assertEquals(OptionalInt.of(2), burning.next(Set.of(OTHER)));
	}

	@Test
	void laLavaNoAceptaNuncaLoValioso() {
		ChestChoice noValuables = new ChestChoice(List.of(LAVA, STONE), kind -> true);
		assertEquals(false, noValuables.accepts(0, OTHER));
		assertEquals(false, noValuables.accepts(0, Deposit.Kind.KEEP));
		assertEquals(OptionalInt.of(1), noValuables.next(Set.of(OTHER)));
		noValuables.visited(1, true);
		assertEquals(OptionalInt.empty(), noValuables.next(Set.of(OTHER)));
		// Con su cofre probado, lo valioso espera: la lava no es salida.
		burning.visited(2, true);
		assertEquals(OptionalInt.empty(), burning.next(Set.of(OTHER)));
	}

	private boolean stoneFull;
	private boolean cobbleFull;
	private final ChestChoice twoQuotas = new ChestChoice(List.of(STONE, LAVA, STONE),
		kind -> kind == Deposit.Kind.STONE ? stoneFull : cobbleFull);
	private static final Set<Deposit.Kind> TWO = Set.of(Deposit.Kind.STONE, Deposit.Kind.COBBLE);

	@Test
	void cadaTipoVaALaLavaSoloConSuCuotaLlena() {
		stoneFull = true;
		assertEquals(OptionalInt.of(1), twoQuotas.next(TWO));
		assertEquals(true, twoQuotas.burns(Deposit.Kind.STONE));
		assertEquals(false, twoQuotas.burns(Deposit.Kind.COBBLE));
		twoQuotas.visited(1, false);
		// El cobblestone que queda va a su cofre.
		assertEquals(OptionalInt.of(0), twoQuotas.next(Set.of(Deposit.Kind.COBBLE)));
	}

	@Test
	void sinSitioParaElOtroSeVuelveALaLava() {
		stoneFull = true;
		twoQuotas.visited(1, false);
		twoQuotas.visited(0, true);
		assertEquals(OptionalInt.of(2), twoQuotas.next(Set.of(Deposit.Kind.COBBLE)));
		twoQuotas.visited(2, true);
		assertEquals(OptionalInt.of(1), twoQuotas.next(Set.of(Deposit.Kind.COBBLE)));
		assertEquals(true, twoQuotas.burns(Deposit.Kind.COBBLE));
		twoQuotas.visited(1, false);
		assertEquals(OptionalInt.empty(), twoQuotas.next(Set.of(Deposit.Kind.COBBLE)));
	}

	@Test
	void unaEstacionInservibleNoSeRepiteEnElViaje() {
		cobbleFull = true;
		twoQuotas.visited(1, true);
		assertEquals(OptionalInt.of(0), twoQuotas.next(TWO));
		twoQuotas.visited(0, true);
		twoQuotas.visited(2, true);
		assertEquals(OptionalInt.empty(), twoQuotas.next(TWO));
	}
}
