package dev.benchclient.core;

import static dev.benchclient.core.Deposit.Kind.COBBLE;
import static dev.benchclient.core.Deposit.Kind.KEEP;
import static dev.benchclient.core.Deposit.Kind.OTHER;
import static dev.benchclient.core.Deposit.Kind.STONE;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class DepositTest {
	private static Deposit.Stack stack(int slot, Deposit.Kind kind, int count) {
		return new Deposit.Stack(slot, kind, count);
	}

	@Test
	void conservaHerramientasYUnMontonDePiedra() {
		assertEquals(List.of(2, 3, 4), Deposit.toDeliver(List.of(
			stack(0, KEEP, 1), stack(1, STONE, 64), stack(2, STONE, 64), stack(3, STONE, 30), stack(4, OTHER, 5))));
	}

	@Test
	void laReservaSumaLosDosTiposDePiedra() {
		assertEquals(List.of(), Deposit.toDeliver(List.of(stack(0, STONE, 40), stack(1, COBBLE, 24))));
		assertEquals(List.of(2), Deposit.toDeliver(List.of(stack(0, STONE, 40), stack(1, COBBLE, 30), stack(2, STONE, 10))));
	}

	@Test
	void conPocaPiedraNoEntregaNinguna() {
		assertEquals(List.of(), Deposit.toDeliver(List.of(stack(0, STONE, 40), stack(1, KEEP, 1))));
	}

	@Test
	void conVariosMontonesAMediasGuardaAlMenosLaReserva() {
		// 40 solo no llega: se queda también el de 30, y se entrega el de 10.
		assertEquals(List.of(2), Deposit.toDeliver(List.of(stack(0, STONE, 30), stack(1, STONE, 40), stack(2, STONE, 10))));
	}
}
