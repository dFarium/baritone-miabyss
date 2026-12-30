package dev.benchclient.sim;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ItemTest {
	/** Un parche puesto encima de un objeto lo saca, no lo deja preso. */
	@Test
	void unObjetoMetidoEnUnBloqueSale() {
		BlockWorld world = new BlockWorld(-2, -2, -2, 2, 2, 2);
		for (int x = -2; x <= 2; x++) {
			for (int y = -2; y <= 2; y++) {
				for (int z = -2; z <= 2; z++) world.set(x, y, z, y < 0 || x == 0 && y == 0 && z == 0 ? "minecraft:stone" : "minecraft:air");
			}
		}
		Item item = new Item(1, "minecraft:stone", 1, 64, 0.5, 0, 0.5, 0, 0, 0, 0);
		for (int tick = 0; tick < 40; tick++) item.tick(world);
		assertTrue(item.y >= 1 || item.x < 0 || item.x > 1 || item.z < 0 || item.z > 1, item.x + " " + item.y + " " + item.z);
	}
}
