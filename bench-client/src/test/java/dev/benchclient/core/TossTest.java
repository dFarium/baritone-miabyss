package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TossTest {
	/**
	 * La estación recomendada: lava en 0,0,0, un bloque delante (z=1) y la casilla para pararse en z=2. Suelo bajo
	 * y=0, roca detrás y a los lados de la lava, y techo a tres de alto.
	 */
	private static final class Station implements Toss.World {
		boolean lava = true;
		boolean wall = false;
		private final Set<String> open = Set.of("0 0 0", "0 0 2", "-1 0 2", "1 0 2");

		private boolean solid(int x, int y, int z) {
			if (wall && z == 1) return true;
			if (y < 0 || y >= 3 || z < 0) return true;
			if (y > 0) return false;
			return !open.contains(x + " " + y + " " + z) && z < 2;
		}

		@Override
		public boolean collides(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
			for (int x = (int) Math.floor(minX); x < maxX; x++) {
				for (int y = (int) Math.floor(minY); y < maxY; y++) {
					for (int z = (int) Math.floor(minZ); z < maxZ; z++) {
						if (solid(x, y, z)) return true;
					}
				}
			}
			return false;
		}

		@Override
		public boolean lava(int x, int y, int z) {
			return lava && x == 0 && y == 0 && z == 0;
		}
	}

	private static OptionalDouble pitch(Station station, double x, double z) {
		return Toss.pitch(station, x, 1.62, z, 0, 0, 0);
	}

	@Test
	void desdeLaCasillaDeParadaHayUnTiroQueSiempreCaeEnLaLava() {
		Station station = new Station();
		// Con el margen de llegada del worker (0,4) alrededor del centro.
		for (double[] at : new double[][] {{0.5, 2.5}, {0.1, 2.5}, {0.9, 2.5}, {0.5, 2.3}, {0.5, 2.8}}) {
			OptionalDouble found = pitch(station, at[0], at[1]);
			assertTrue(found.isPresent(), "desde " + at[0] + " " + at[1]);
			assertTrue(Toss.lands(station, at[0], 1.62, at[1], Toss.yaw(at[0], at[1], 0, 0), (float) found.getAsDouble(), 0, 0, 0, 0, 0, 0));
		}
	}

	@Test
	void sinLavaConUnMuroODesdeLejosNoHayTiro() {
		Station dry = new Station();
		dry.lava = false;
		assertFalse(pitch(dry, 0.5, 2.5).isPresent());
		Station blocked = new Station();
		blocked.wall = true;
		assertFalse(pitch(blocked, 0.5, 2.5).isPresent());
		assertFalse(pitch(new Station(), 0.5, 12.5).isPresent());
	}

	@Test
	void unTiroHaciaElSueloSeQuedaEnElBloque() {
		assertFalse(Toss.lands(new Station(), 0.5, 1.62, 2.5, Toss.yaw(0.5, 2.5, 0, 0), 60, 0, 0, 0, 0, 0, 0));
	}
}
