package dev.benchclient.simgame;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.SplittableRandom;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class LootTest {
	@BeforeAll
	static void start() {
		VanillaData.start();
	}

	/** Con el formato de 26.3 mal leído salía siempre lo de Toque de seda. */
	@Test
	void silkTouchAndFortuneDropDifferentThings() {
		assertEquals("minecraft:stone", item(Blocks.STONE, true, 0));
		assertEquals("minecraft:cobblestone", item(Blocks.STONE, false, 3));
		assertEquals("minecraft:coal_ore", item(Blocks.COAL_ORE, true, 0));
		assertEquals("minecraft:coal", item(Blocks.COAL_ORE, false, 3));
		assertEquals("minecraft:raw_iron", item(Blocks.IRON_ORE, false, 3));
	}

	private static String item(net.minecraft.world.level.block.Block block, boolean silk, int fortune) {
		List<Loot.Drop> drops = Loot.of(block, silk, fortune, new SplittableRandom(1));
		assertEquals(1, drops.size(), drops.toString());
		return drops.getFirst().item();
	}
}
