package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ThreatsTest {
	private final Threats.Alarm alarm = new Threats.Alarm();

	@Test
	void elModeloDaElNombreYLoDesconocidoEsPeligroso() {
		assertEquals(Optional.of("silkfang"), Threats.mob("modelengine:silkfang/body"));
		assertEquals(Optional.empty(), Threats.mob("minecraft:stone"));
		assertEquals(Optional.empty(), Threats.mob(null));
		assertTrue(Threats.dangerous("silkfang"));
		assertTrue(Threats.dangerous("uno_nuevo"));
		assertFalse(Threats.dangerous("praying_skeleton_1"));
	}

	@Test
	void amenazaALaVistaHastaDoceYSinVerHastaCinco() {
		assertTrue(new Threats.Sighting("a", 12, true).threatens());
		assertFalse(new Threats.Sighting("a", 12.1, true).threatens());
		assertFalse(new Threats.Sighting("a", 6, false).threatens());
		assertTrue(new Threats.Sighting("a", 5, false).threatens());
	}

	@Test
	void lasPiezasSeAgrupanPorSoporteOPorCercania() {
		var sightings = Threats.group(List.of(piece("a", 7, 0, 9, false), piece("a", 7, 8, 6, true), piece("a", 8, 0, 3, false),
			piece("b", -1, 0, 4, false), piece("b", -1, 2, 11, true), piece("b", -1, 20, 8, false)));
		assertEquals(List.of(new Threats.Sighting("a", 6, true), new Threats.Sighting("a", 3, false),
			new Threats.Sighting("b", 4, true), new Threats.Sighting("b", 8, false)), sightings);
	}

	private static Threats.Piece piece(String mob, int carrier, double x, double distance, boolean visible) {
		return new Threats.Piece(mob, carrier, x, 0, 0, distance, visible);
	}

	@Test
	void vuelveTrasTreintaSegundosDeCalma() {
		run(1, true, 20);
		run(Threats.CALM_TICKS - 1, false, 20);
		assertTrue(alarm.active());
		run(1, false, 20);
		assertFalse(alarm.active());
	}

	@Test
	void laRecaidaProntoDoblaLaEsperaHastaCincoMinutos() {
		for (int expected : new int[] {600, 1200, 2400, 4800, 6000, 6000}) {
			run(1, true, 20);
			assertEquals(expected, alarm.calmNeeded());
			run(expected, false, 20);
			assertFalse(alarm.active());
			work(Threats.RELAPSE_TICKS - 1);
		}
		// Con dos minutos de trabajo se empieza de nuevo.
		work(1);
		run(1, true, 20);
		assertEquals(Threats.CALM_TICKS, alarm.calmNeeded());
	}

	@Test
	void conPocaVidaSeRetiraYNoVuelveHastaTenerDieciseis() {
		run(1, false, 9);
		assertFalse(alarm.active());
		run(Threats.CALM_TICKS * 2, false, 8);
		run(1, false, 15);
		assertTrue(alarm.active());
		run(1, false, 16);
		assertFalse(alarm.active());
	}

	@Test
	void avisaUnaVezSiLaAmenazaPasaDeCincoMinutos() {
		int warnings = 0;
		for (int i = 0; i < Threats.PERSISTS_TICKS * 2; i++) if (alarm.tick(true, 20, false)) warnings++;
		assertEquals(1, warnings);
	}

	@Test
	void avisaTambienSiLaVidaNoSeRecupera() {
		int warnings = 0;
		for (int i = 0; i < Threats.PERSISTS_TICKS * 2; i++) if (alarm.tick(false, 8, false)) warnings++;
		assertEquals(1, warnings);
	}

	private void run(int ticks, boolean threat, double health) {
		for (int i = 0; i < ticks; i++) alarm.tick(threat, health, false);
	}

	private void work(int ticks) {
		for (int i = 0; i < ticks; i++) alarm.tick(false, 20, true);
	}
}
