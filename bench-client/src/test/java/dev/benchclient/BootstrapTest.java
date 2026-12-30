package dev.benchclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.simgame.VanillaData;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.Test;

class BootstrapTest {
	@Test
	void losTiposDelJuegoArrancanSinCliente() {
		VanillaData.start();
		assertTrue(Blocks.STONE.defaultBlockState().is(BlockTags.MINEABLE_WITH_PICKAXE));
		assertTrue(Fluids.LAVA.defaultFluidState().is(FluidTags.LAVA));
		assertEquals(64, new ItemStack(Items.COBBLESTONE, 64).getMaxStackSize());
		assertEquals(9, new ItemStack(Items.NETHERITE_PICKAXE).getDestroySpeed(Blocks.STONE.defaultBlockState()));
	}
}
