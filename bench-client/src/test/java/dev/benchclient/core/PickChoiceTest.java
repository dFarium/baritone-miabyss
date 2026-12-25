package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.benchclient.core.PickChoice.Pick;
import java.util.List;
import org.junit.jupiter.api.Test;

class PickChoiceTest {
	private static final Pick SILK = new Pick(0, true, 0);
	private static final Pick FORTUNE = new Pick(1, false, 3);
	private static final Pick PLAIN = new Pick(2, false, 0);

	private static int choose(int selected, boolean ore, boolean wantStone, Pick... picks) {
		return PickChoice.choose(List.of(picks), selected, ore, wantStone);
	}

	@Test
	void unPicoGastadoNoSeEligeNuncaYSinServibleNoSePica() {
		Pick worn = new Pick(0, true, 0, 5);
		Pick almost = new Pick(1, false, 3, 5.1);
		assertEquals(1, choose(0, false, true, worn, almost));
		assertEquals(PickChoice.WORN, choose(0, false, true, worn, new Pick(1, false, 3, 2)));
		assertEquals(PickChoice.NONE, choose(0, false, true));
		assertEquals(false, PickChoice.usable(List.of(worn)));
		assertEquals(true, PickChoice.usable(List.of(worn, almost)));
	}

	@Test
	void conUnSoloPicoSiempreEseAunqueNoEsteEnLaMano() {
		assertEquals(-1, choose(3, true, true));
		assertEquals(0, choose(3, true, true, SILK));
		assertEquals(0, choose(0, false, false, SILK));
		assertEquals(2, choose(1, false, true, PLAIN));
	}

	@Test
	void elMineralConFortunaYSiNoSinToqueDeSeda() {
		assertEquals(1, choose(0, true, true, SILK, FORTUNE, PLAIN));
		assertEquals(1, choose(2, true, false, SILK, FORTUNE, PLAIN));
		assertEquals(2, choose(0, true, true, SILK, PLAIN));
		assertEquals(4, choose(0, true, true, SILK, new Pick(3, true, 0), new Pick(4, false, 0)));
		// La mayor Fortuna.
		assertEquals(5, choose(1, true, false, FORTUNE, new Pick(5, false, 4)));
	}

	@Test
	void conSoloToqueDeSedaElMineralVaConElQueHaya() {
		assertEquals(3, choose(3, true, false, SILK, new Pick(3, true, 0)));
	}

	@Test
	void mientrasFalteStoneElDeToqueDeSeda() {
		assertEquals(0, choose(1, false, true, SILK, FORTUNE));
		// Sin él, el otro.
		assertEquals(2, choose(2, false, true, FORTUNE, PLAIN));
	}

	@Test
	void conLaCuotaDeStoneLlenaUnoSinToqueDeSeda() {
		assertEquals(1, choose(0, false, false, SILK, FORTUNE));
		assertEquals(0, choose(0, false, false, SILK, new Pick(3, true, 0)));
	}

	@Test
	void aIgualdadElSeleccionado() {
		assertEquals(2, choose(2, false, false, SILK, FORTUNE, PLAIN));
		assertEquals(1, choose(1, false, false, SILK, FORTUNE, PLAIN));
		// Sin un pico en la mano, el primero.
		assertEquals(1, choose(8, false, false, SILK, FORTUNE, PLAIN));
	}
}
