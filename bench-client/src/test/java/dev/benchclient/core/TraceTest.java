package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TraceTest {
	@BeforeEach
	void on() {
		Trace.enable(true);
	}

	@AfterEach
	void off() {
		Trace.enable(false);
	}

	@Test
	void apagada_no_anota_nada() {
		Trace.enable(false);
		Trace.state(Trace.Do.COME);
		Trace.strike(1, 2, 3, true);
		Trace.goal(1, 2, 3);
		Trace.item(7);
		Trace.finish(true);
		assertEquals(Trace.Do.OTRO, Trace.current());
		assertFalse(Trace.walk());
		assertNull(Trace.block());
		assertNull(Trace.goal());
		assertNull(Trace.item());
	}

	@Test
	void cada_tick_empieza_vacio() {
		Trace.wall();
		Trace.strike(1, 2, 3, false);
		Trace.goal(1, 2, 3);
		Trace.item(7);
		Trace.finish(true);
		Trace.begin();
		assertEquals(Trace.Do.OTRO, Trace.current());
		assertFalse(Trace.walk());
		assertNull(Trace.block());
		assertNull(Trace.goal());
		assertNull(Trace.item());
		Trace.strike(1, 2, 3, false);
		assertEquals(Trace.Do.MINA_PIEDRA, Trace.current());
	}

	@Test
	void golpear_manda_sobre_lo_demas() {
		Trace.state(Trace.Do.OBJETO_CAMINO);
		Trace.strike(1, 2, 3, true);
		Trace.state(Trace.Do.OBJETO_CAMINO);
		Trace.block(9, 9, 9);
		Trace.finish(true);
		assertEquals(Trace.Do.MINA_MINERAL, Trace.current());
		assertTrue(Trace.walk());
		assertArrayEquals(new int[] {1, 2, 3}, Trace.block());
	}

	@Test
	void en_la_pared_el_golpe_es_de_pared() {
		Trace.wall();
		Trace.strike(1, 2, 3, true);
		assertEquals(Trace.Do.PARED_MINA, Trace.current());
	}

	@Test
	void parado_o_andando_segun_las_teclas() {
		Trace.state(Trace.Do.MINA_PAUSA);
		Trace.finish(false);
		assertEquals(Trace.Do.MINA_PAUSA, Trace.current());
		Trace.finish(true);
		assertEquals(Trace.Do.MUEVE_CARRIL, Trace.current());
		Trace.state(Trace.Do.REPASO_MIRA);
		Trace.finish(true);
		assertEquals(Trace.Do.REPASO_CAMINO, Trace.current());
		Trace.state(Trace.Do.PARED_ESPERA);
		Trace.finish(true);
		assertEquals(Trace.Do.PARED_ESPERA, Trace.current());
	}

	@Test
	void el_texto_es_el_de_la_tabla() {
		assertEquals("mina-piedra", Trace.Do.MINA_PIEDRA.text());
		assertEquals("depo-pociones", Trace.Do.DEPO_POCIONES.text());
		assertEquals("otro", Trace.Do.OTRO.text());
		assertTrue(Trace.Do.MINA_PAUSA.mining());
		assertFalse(Trace.Do.PARED_MINA.mining());
	}
}
