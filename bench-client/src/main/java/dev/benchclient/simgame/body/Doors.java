package dev.benchclient.simgame.body;

import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Pulsar una puerta de madera: cambia `open` en la mitad pulsada y la otra la copia en el mismo tick. La forma de cada
 * estado ya la da `sim.Shapes`. Cada clic alterna: dos seguidos la dejan como estaba.
 */
public final class Doors {
	/** `dy` es dónde está la otra mitad respecto de la pulsada. */
	public record Toggle(BlockState clicked, BlockState other, int dy) {
	}

	private Doors() {
	}

	/** Null si no es una puerta que se abra a mano. */
	public static Toggle use(BlockState state) {
		if (!(state.getBlock() instanceof DoorBlock door) || !door.type().canOpenByHand()) return null;
		BlockState clicked = state.cycle(DoorBlock.OPEN);
		boolean lower = state.getValue(DoorBlock.HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER;
		BlockState other = clicked.setValue(DoorBlock.HALF, lower
			? net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
			: net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER);
		return new Toggle(clicked, other, lower ? 1 : -1);
	}
}
