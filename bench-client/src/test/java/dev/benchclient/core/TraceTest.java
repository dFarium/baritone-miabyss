package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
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
		for (Trace.Do idle : List.of(Trace.Do.MINA_SERVIDOR, Trace.Do.MINA_RITMO, Trace.Do.MINA_BUSCA)) {
			Trace.state(idle);
			Trace.finish(false);
			assertEquals(idle, Trace.current());
			Trace.finish(true);
			assertEquals(Trace.Do.MUEVE_CARRIL, Trace.current());
		}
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
		assertEquals("objeto-final-espera", Trace.Do.OBJETO_FINAL_ESPERA.text());
		assertEquals(38, Trace.Do.values().length);
	}

	@Test
	void una_eleccion_solo_cuando_cambia_el_destino() {
		assertTrue(Trace.chooses("pared", 1));
		Trace.begin();
		assertFalse(Trace.chooses("pared", 1));
		assertTrue(Trace.chooses("parche", 1));
		assertTrue(Trace.chooses("pared", 2));
		Trace.forget("pared");
		assertTrue(Trace.chooses("pared", 2));
		Trace.enable(false);
		assertFalse(Trace.chooses("pared", 3));
	}

	@Test
	void van_los_24_mas_cercanos_con_el_elegido_dentro() {
		List<double[]> others = new ArrayList<>();
		for (int x = 40; x > 0; x--) others.add(new double[] {x, 0, 0});
		Trace.choice("objeto", new double[] {100.04, 0, 0}, others, 0, 0, 0);
		Trace.Choice choice = Trace.takeChoice();
		assertEquals(41, choice.n());
		assertEquals(24, choice.all().size());
		assertArrayEquals(new double[] {100, 0, 0}, choice.to());
		assertArrayEquals(choice.to(), choice.all().get(0));
		assertArrayEquals(new double[] {1, 0, 0}, choice.all().get(1));
		assertArrayEquals(new double[] {23, 0, 0}, choice.all().get(23));
	}

	@Test
	void dos_elecciones_del_mismo_tick_salen_de_una_en_una() {
		Trace.choice("pared", new double[] {1, 2, 3}, List.of(), 0, 0, 0);
		Trace.choice("punto", new double[] {4, 5, 6}, List.of(), 0, 0, 0);
		assertEquals("pared", Trace.takeChoice().of());
		Trace.begin();
		assertEquals("punto", Trace.takeChoice().of());
		assertNull(Trace.takeChoice());
	}
}
