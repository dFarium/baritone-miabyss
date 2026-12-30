package dev.benchclient;

import dev.benchclient.sim.BlockWorld;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/**
 * Una copia del mundo (la del cliente o la del servidor) sobre una caja: los estados del juego, para las consultas de
 * los controladores, y a la par el mundo compacto del motor, para la física. Fuera de la caja no hay nada cargado.
 */
final class SimWorld implements BlockGetter {
	private static final Map<String, BlockState> PARSED = new java.util.concurrent.ConcurrentHashMap<>();

	final int minX, minY, minZ, maxX, maxY, maxZ;
	private final int width, depth;
	private final BlockState[] states;
	final BlockWorld physics;
	/** El texto de cada estado, que el motor pide al cambiar un bloque. */
	private final Map<BlockState, String> names = new HashMap<>();

	SimWorld(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		this.minX = minX;
		this.minY = minY;
		this.minZ = minZ;
		this.maxX = maxX;
		this.maxY = maxY;
		this.maxZ = maxZ;
		width = maxX - minX + 1;
		depth = maxZ - minZ + 1;
		states = new BlockState[width * (maxY - minY + 1) * depth];
		physics = new BlockWorld(minX, minY, minZ, maxX, maxY, maxZ);
	}

	static BlockState parse(String state) {
		return PARSED.computeIfAbsent(state, text -> {
			try {
				return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
			} catch (com.mojang.brigadier.exceptions.CommandSyntaxException error) {
				throw new IllegalArgumentException("Estado de bloque ilegible: " + text, error);
			}
		});
	}

	boolean inside(int x, int y, int z) {
		return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
	}

	void set(BlockPos pos, BlockState state) {
		if (!inside(pos.getX(), pos.getY(), pos.getZ())) return;
		states[index(pos.getX(), pos.getY(), pos.getZ())] = state;
		physics.set(pos.getX(), pos.getY(), pos.getZ(), names.computeIfAbsent(state, BlockStateParser::serialize));
	}

	private int index(int x, int y, int z) {
		return ((y - minY) * depth + (z - minZ)) * width + (x - minX);
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		if (!inside(pos.getX(), pos.getY(), pos.getZ())) return Blocks.VOID_AIR.defaultBlockState();
		BlockState state = states[index(pos.getX(), pos.getY(), pos.getZ())];
		return state == null ? Blocks.VOID_AIR.defaultBlockState() : state;
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return getBlockState(pos).getFluidState();
	}

	@Override
	public BlockEntity getBlockEntity(BlockPos pos) {
		return null;
	}

	@Override
	public int getHeight() {
		return maxY - minY + 1;
	}

	@Override
	public int getMinY() {
		return minY;
	}
}
