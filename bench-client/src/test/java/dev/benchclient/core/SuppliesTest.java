package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.core.Supplies.Kind;
import dev.benchclient.core.Supplies.Situation;
import dev.benchclient.core.Supplies.Status;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SuppliesTest {
	private static Status status(Situation situation, int haste, int blocks, boolean trip, int food, boolean hurt) {
		return new Status(situation, haste, () -> blocks, trip, food, hurt);
	}

	@Test
	void sebeExcavandoCuandoElEfectoSeAcaba() {
		assertTrue(Supplies.wantsPotion(status(Situation.MINING, 0, 500, false, 20, false)));
		assertTrue(Supplies.wantsPotion(status(Situation.MINING, 50, 150, false, 20, false)));
		assertFalse(Supplies.wantsPotion(status(Situation.MINING, 51, 500, false, 20, false)));
		assertFalse(Supplies.wantsPotion(status(Situation.MINING, 0, 149, false, 20, false)));
		assertFalse(Supplies.wantsPotion(status(Situation.MINING, 0, 500, true, 20, false)));
		for (Situation other : List.of(Situation.REVIEW, Situation.IDLE, Situation.MOVING)) {
			assertFalse(Supplies.wantsPotion(status(other, 0, 500, false, 20, false)));
		}
	}

	@Test
	void comeConHambreOHeridoYTambienEnElRepaso() {
		assertTrue(Supplies.wantsFood(status(Situation.REVIEW, 0, 0, false, 14, false)));
		assertTrue(Supplies.wantsFood(status(Situation.MINING, 0, 0, true, 14, false)));
		assertFalse(Supplies.wantsFood(status(Situation.MINING, 0, 0, false, 15, false)));
		assertTrue(Supplies.wantsFood(status(Situation.IDLE, 0, 0, false, 17, true)));
		assertFalse(Supplies.wantsFood(status(Situation.IDLE, 0, 0, false, 18, true)));
		assertFalse(Supplies.wantsFood(status(Situation.MOVING, 0, 0, false, 2, true)));
		assertTrue(Supplies.starving(status(Situation.MINING, 0, 0, false, 3, false)));
		assertFalse(Supplies.starving(status(Situation.MINING, 0, 0, true, 3, false)));
		assertFalse(Supplies.starving(status(Situation.MINING, 0, 0, false, 4, false)));
	}

	@Test
	void completaSoloLoQueFalta() {
		assertEquals(3, Supplies.target(Kind.POTION, 0, false));
		assertEquals(3, Supplies.target(Kind.POTION, 2, false));
		assertEquals(0, Supplies.target(Kind.POTION, 3, false));
		assertEquals(32, Supplies.target(Kind.FOOD, 15, false));
		assertEquals(0, Supplies.target(Kind.FOOD, 16, false));
	}

	@Test
	void avisaUnaVezHastaQueVuelveAHaber() {
		Supplies.Once once = new Supplies.Once();
		assertTrue(once.report(true));
		assertFalse(once.report(true));
		assertFalse(once.report(false));
		assertTrue(once.report(true));
	}

	@Test
	void reconoceElPrefabDeGearyEnLosDatosDelObjeto() {
		Set<String> ids = Set.of(Supplies.PREFAB);
		assertTrue(Supplies.prefab(Map.of("PublicBukkitValues", Map.of("geary:prefabs", List.of("x:y", Supplies.PREFAB))), ids));
		assertTrue(Supplies.prefab(Map.of("geary:prefabs", Supplies.PREFAB), ids));
		byte[] name = Supplies.PREFAB.getBytes(StandardCharsets.UTF_8);
		// Lista CBOR de un texto: 0x81, 0x78, longitud y los bytes.
		byte[] cbor = new byte[name.length + 3];
		cbor[0] = (byte) 0x81;
		cbor[1] = 0x78;
		cbor[2] = (byte) name.length;
		System.arraycopy(name, 0, cbor, 3, name.length);
		assertTrue(Supplies.prefab(Map.of("geary:prefabs", cbor), ids));
		assertFalse(Supplies.prefab(Map.of("geary:prefabs", cbor), Set.of("mineinabyss:haste_potion")));
		assertFalse(Supplies.prefab(Map.of("geary:prefabs", "mineinabyss:haste_potion"), ids));
		// El identificador en otro dato no cuenta.
		assertFalse(Supplies.prefab(Map.of("name", Supplies.PREFAB), ids));
	}

	@Test
	void conMochilasSeLlevanMasPociones() {
		assertEquals(8, Supplies.target(Supplies.Kind.POTION, 3, true));
		assertEquals(0, Supplies.target(Supplies.Kind.POTION, 8, true));
		assertEquals(0, Supplies.target(Supplies.Kind.FOOD, 16, true));
	}
}
