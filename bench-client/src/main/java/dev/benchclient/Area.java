package dev.benchclient;

import net.minecraft.core.BlockPos;

/** Volumen a despejar, con ambos extremos incluidos. */
record Area(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
	boolean contains(BlockPos pos) {
		return pos.getX() >= minX && pos.getX() <= maxX && pos.getY() >= minY && pos.getY() <= maxY
			&& pos.getZ() >= minZ && pos.getZ() <= maxZ;
	}
}
