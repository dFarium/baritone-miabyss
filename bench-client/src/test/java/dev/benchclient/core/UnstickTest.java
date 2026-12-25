package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class UnstickTest {
	/** Un paso de 0,1 en la dirección de ocho más cercana, sin entrar en la esquina: x menor de 0,3 con z mayor de −0,3. */
	private static double[] walk(double x, double z, double[] to) {
		long step = Math.round(Math.atan2(to[1] - z, to[0] - x) / (Math.PI / 4));
		double nextX = x + 0.1 * Math.cos(step * Math.PI / 4);
		double nextZ = z + 0.1 * Math.sin(step * Math.PI / 4);
		if (nextX < 0.3 && z > -0.3 - 1e-9 || nextX < 0.24) nextX = x;
		if (nextX < 0.3 && nextZ > -0.3) nextZ = z;
		return new double[] {nextX, nextZ};
	}

	@Test
	void saleDeLaEsquinaEnLaQueSeEmpujaDeFrente() {
		// Las distancias de la corrida del 2026-12-25: 0,22 a un lado y 0,8 al frente.
		double[] pos = {0.28, -0.3};
		Unstick unstick = new Unstick();
		for (int tick = 0; tick < 60 && Math.hypot(0.5 - pos[0], 0.5 - pos[1]) >= 0.4; tick++) {
			pos = walk(pos[0], pos[1], unstick.aim(pos[0], pos[1], 0.5, 0.5));
		}
		assertTrue(Math.hypot(0.5 - pos[0], 0.5 - pos[1]) < 0.4, pos[0] + " " + pos[1]);
	}

	@Test
	void avanzandoVaDerecho() {
		Unstick unstick = new Unstick();
		for (int tick = 0; tick < 20; tick++) {
			assertArrayEquals(new double[] {5, 1}, unstick.aim(tick * 0.1, 0, 5, 1));
		}
	}

	@Test
	void siCorrigiendoTampocoAvanzaPruebaElOtroEje() {
		Unstick unstick = new Unstick();
		boolean alongX = false;
		boolean alongZ = false;
		for (int tick = 0; tick < 40; tick++) {
			double[] to = unstick.aim(0, 0, 0.3, 0.8);
			alongX |= to[0] == 0.3 && to[1] == 0;
			alongZ |= to[0] == 0 && to[1] == 0.8;
		}
		assertTrue(alongX && alongZ);
	}
}
