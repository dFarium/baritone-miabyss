package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.benchclient.core.Flood.Reach;
import org.junit.jupiter.api.Test;

class FloodTest {
	/**
	 * Un nivel, con los pies a 0: `#` no se puede pisar (un hueco demasiado hondo para volver); la fila es Z y la
	 * columna X. Fuera de la rejilla tampoco.
	 */
	private static Reach reaches(int fromX, int fromZ, int toX, int toZ, String... rows) {
		return Flood.from(fromX, 0, fromZ, 1000, terrain((x, z) -> x < 0 || z < 0 || z >= rows.length || x >= rows[z].length()
			|| rows[z].charAt(x) == '#' ? -10 : 0)).to(toX, 0, toZ);
	}

	/** Terreno macizo hasta la altura de cada columna: los pies van encima. */
	private static Flood.Terrain terrain(Heights heights) {
		return new Flood.Terrain() {
			@Override
			public boolean loaded(int x, int z) {
				return x < 100;
			}

			@Override
			public boolean open(int x, int y, int z) {
				return y >= heights.at(x, z);
			}
		};
	}

	private interface Heights {
		int at(int x, int z);
	}

	/** Un pasillo a lo largo de X con esas alturas de suelo; a los lados, paredes. */
	private static Flood.Terrain corridor(int... floors) {
		return terrain((x, z) -> z != 0 || x < 0 || x >= floors.length ? 100 : floors[x]);
	}

	@Test
	void rodeaUnHuecoPeroNoLoSalta() {
		assertEquals(Reach.YES, reaches(0, 0, 2, 0, ".#.", ".#.", "..."));
		assertEquals(Reach.NO, reaches(0, 0, 2, 0, ".#.", ".#.", ".#."));
	}

	@Test
	void noPasaEnDiagonalEntreDosHuecos() {
		assertEquals(Reach.NO, reaches(0, 0, 1, 1, ".#", "#."));
	}

	@Test
	void saleDeUnaCasillaNoPisableYNoLlegaAUnaQueNoLoEs() {
		assertEquals(Reach.YES, reaches(0, 0, 1, 0, "#."));
		assertEquals(Reach.NO, reaches(0, 0, 1, 0, ".#"));
		assertEquals(Reach.YES, reaches(1, 0, 1, 0, ".#"));
	}

	@Test
	void subeDeUnoEnUnoYBajaHastaTres() {
		Flood.Terrain stairs = corridor(0, -1, -2, -3);
		assertEquals(Reach.YES, Flood.from(0, 0, 0, 100, stairs).to(3, -3, 0));
		assertEquals(Reach.YES, Flood.from(3, -3, 0, 100, stairs).to(0, 0, 0));
		Flood.Terrain cliff = corridor(0, -3);
		assertEquals(Reach.YES, Flood.from(0, 0, 0, 100, cliff).to(1, -3, 0));
		assertEquals(Reach.NO, Flood.from(1, -3, 0, 100, cliff).to(0, 0, 0));
		assertEquals(Reach.NO, Flood.from(0, 0, 0, 100, corridor(0, -4)).to(1, -4, 0));
	}

	@Test
	void sinSitioParaLaCabezaNoSube() {
		// Un bloque a la altura 2 sobre la casilla de salida: no se puede saltar al escalón.
		Flood.Terrain low = new Flood.Terrain() {
			@Override
			public boolean loaded(int x, int z) {
				return true;
			}

			@Override
			public boolean open(int x, int y, int z) {
				if (z != 0 || x < 0 || x > 1 || x == 0 && y == 2) return false;
				return y >= x;
			}
		};
		assertEquals(Reach.NO, Flood.from(0, 0, 0, 100, low).to(1, 1, 0));
	}

	@Test
	void conTopeOChunksSinCargarNoSeSabe() {
		Flood.Terrain flat = terrain((x, z) -> 0);
		assertEquals(Reach.UNKNOWN, Flood.from(0, 0, 0, 50, flat).to(90, 0, 0));
		Flood.Terrain strip = terrain((x, z) -> z != 0 || x < 0 ? 100 : 0);
		// El pasillo entra en chunks sin cargar (x = 100): lo de más allá no se puede negar.
		assertEquals(Reach.UNKNOWN, Flood.from(0, 0, 0, 1000, strip).to(120, 0, 0));
		assertEquals(Reach.YES, Flood.from(0, 0, 0, 1000, strip).to(99, 0, 0));
	}
}
