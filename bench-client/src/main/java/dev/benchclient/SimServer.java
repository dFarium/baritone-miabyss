package dev.benchclient;

import dev.benchclient.sim.Items;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/** El mundo del servidor y sus objetos, uno solo para todos los jugadores de una simulación. */
final class SimServer {
	final SimWorld world;
	final Items items;
	final List<SimGame> games = new ArrayList<>();
	int nextItem = 1;
	/** Cada cambio de bloque: la casilla y {antes, después}. */
	BiConsumer<BlockPos, BlockState[]> changed = (pos, states) -> {};

	SimServer(SimWorld world) {
		this.world = world;
		items = new Items(world.physics);
	}
}
