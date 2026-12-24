package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TransferTest {
	/** Cofre simulado: el cliente predice cada clic y, al volver a abrir, manda lo que de verdad tiene el servidor. */
	private static final class Fake implements Transfer.Chest {
		final Map<Integer, Integer> server = new HashMap<>();
		final List<Integer> clicks = new ArrayList<>();
		final List<Integer> clickTicks = new ArrayList<>();
		/** Cuántas veces rechaza el servidor el clic sobre cada casilla. */
		final Map<Integer, Integer> rejections = new HashMap<>();
		boolean open;
		boolean answers = true;
		/** Huecos del cofre; cada montón ocupa uno. */
		int room = 54;
		int opens;
		int now;

		Fake(int stacks) {
			for (int i = 0; i < stacks; i++) server.put(54 + i, 64);
		}

		public void open() {
			opens++;
			open = answers;
		}

		public boolean isOpen() {
			return open;
		}

		public List<Deposit.Stack> inventory() {
			return server.keySet().stream().sorted().map(slot -> new Deposit.Stack(slot, Deposit.Kind.OTHER, 64)).toList();
		}

		public void click(int slot) {
			clicks.add(slot);
			clickTicks.add(now);
			if (rejections.merge(slot, -1, Integer::sum) < 0 && room > 0 && server.remove(slot) != null) room--;
		}

		public boolean fits(int slot) {
			return room > 0;
		}

		public void close() {
			open = false;
		}

		boolean run(Transfer transfer, int ticks) {
			for (; now < ticks; now++) if (transfer.tick()) return true;
			return false;
		}
	}

	@Test
	void entregaTodoYLoConfirmaVolviendoAAbrir() {
		Fake chest = new Fake(3);
		Transfer transfer = new Transfer(chest);
		assertEquals(true, chest.run(transfer, 200));
		assertEquals(List.of(54, 55, 56), chest.clicks);
		assertEquals(2, chest.opens);
		assertEquals(3, transfer.delivered());
		assertEquals(false, transfer.full());
		assertEquals(false, chest.open);
		assertEquals(Transfer.CLICK_TICKS, chest.clickTicks.get(1) - chest.clickTicks.get(0));
	}

	@Test
	void reintentaLoQueElServidorNoConfirma() {
		Fake chest = new Fake(3);
		chest.rejections.put(55, 1);
		Transfer transfer = new Transfer(chest);
		assertEquals(true, chest.run(transfer, 300));
		assertEquals(List.of(54, 55, 56, 55), chest.clicks);
		assertEquals(3, transfer.delivered());
	}

	@Test
	void seRindeSiSiempreSeRechaza() {
		Fake chest = new Fake(1);
		chest.rejections.put(54, 100);
		assertThrows(IllegalStateException.class, () -> chest.run(new Transfer(chest), 1000));
		assertEquals(Transfer.ROUNDS, chest.clicks.size());
	}

	@Test
	void siLaVentanaSeCierraSolaRetomaSinRepetirLoEntregado() {
		Fake chest = new Fake(3);
		Transfer transfer = new Transfer(chest);
		while (chest.clicks.isEmpty()) chest.run(transfer, chest.now + 1);
		chest.open = false;
		assertEquals(true, chest.run(transfer, 300));
		assertEquals(List.of(54, 55, 56), chest.clicks);
	}

	@Test
	void unTraspasoNuevoSoloEntregaLoQueQueda() {
		// Tras un cierre del juego se empieza de cero con lo que el jugador aún lleva.
		Fake chest = new Fake(3);
		chest.server.remove(54);
		Transfer transfer = new Transfer(chest);
		assertEquals(true, chest.run(transfer, 200));
		assertEquals(List.of(55, 56), chest.clicks);
		assertEquals(2, transfer.delivered());
	}

	@Test
	void unCofreLlenoNoEsUnFalloYSeEntregaLoQueCabe() {
		Fake chest = new Fake(3);
		chest.room = 2;
		Transfer transfer = new Transfer(chest);
		assertEquals(true, chest.run(transfer, 300));
		assertEquals(true, transfer.full());
		assertEquals(2, transfer.delivered());
		assertEquals(false, chest.open);
	}

	@Test
	void sinSitioDesdeElPrincipioNoSeHaceNingunClic() {
		Fake chest = new Fake(2);
		chest.room = 0;
		Transfer transfer = new Transfer(chest);
		assertEquals(true, chest.run(transfer, 200));
		assertEquals(true, transfer.full());
		assertEquals(List.of(), chest.clicks);
	}

	@Test
	void sinVentanaFallaConUnTope() {
		Fake chest = new Fake(1);
		chest.answers = false;
		assertThrows(IllegalStateException.class, () -> chest.run(new Transfer(chest), 1000));
	}
}
