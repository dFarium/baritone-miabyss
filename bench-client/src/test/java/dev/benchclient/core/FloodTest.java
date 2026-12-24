package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FloodTest {
	/** `#` no se puede pisar; la fila es Z y la columna X. */
	private static boolean reaches(int fromX, int fromZ, int toX, int toZ, String... rows) {
		return Flood.reaches(0, 0, rows[0].length() - 1, rows.length - 1, fromX, fromZ, toX, toZ,
			(x, z) -> rows[z].charAt(x) != '#');
	}

	@Test
	void rodeaUnHuecoPeroNoLoSalta() {
		assertTrue(reaches(0, 0, 2, 0, ".#.", ".#.", "..."));
		assertFalse(reaches(0, 0, 2, 0, ".#.", ".#.", ".#."));
	}

	@Test
	void noPasaEnDiagonalEntreDosHuecos() {
		assertFalse(reaches(0, 0, 1, 1, ".#", "#."));
	}

	@Test
	void saleDeUnaCasillaNoPisableYNoLlegaAUnaQueNoLoEs() {
		assertTrue(reaches(0, 0, 1, 0, "#."));
		assertFalse(reaches(0, 0, 1, 0, ".#"));
		assertTrue(reaches(1, 0, 1, 0, ".#"));
	}
}
