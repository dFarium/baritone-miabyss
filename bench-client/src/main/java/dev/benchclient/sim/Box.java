package dev.benchclient.sim;

/** Una caja alineada con los ejes, en coordenadas de mundo. */
public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
	public Box move(double x, double y, double z) {
		return new Box(minX + x, minY + y, minZ + z, maxX + x, maxY + y, maxZ + z);
	}

	/** Estirada hacia donde apunta el movimiento. */
	public Box expand(double x, double y, double z) {
		return new Box(minX + Math.min(x, 0), minY + Math.min(y, 0), minZ + Math.min(z, 0),
			maxX + Math.max(x, 0), maxY + Math.max(y, 0), maxZ + Math.max(z, 0));
	}

	public Box inflate(double x, double y, double z) {
		return new Box(minX - x, minY - y, minZ - z, maxX + x, maxY + y, maxZ + z);
	}

	public boolean intersects(Box other) {
		return minX < other.maxX && maxX > other.minX && minY < other.maxY && maxY > other.minY && minZ < other.maxZ && maxZ > other.minZ;
	}
}
