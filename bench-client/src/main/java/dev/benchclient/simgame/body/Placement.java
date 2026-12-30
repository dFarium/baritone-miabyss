package dev.benchclient.simgame.body;

import java.util.List;
import dev.benchclient.sim.Box;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Si se puede poner un bloque pulsando la cara de otro. La misma regla vale para lo que predice el cliente (con lo que
 * ve) y para lo que decide el servidor (con la verdad). Los objetos tirados no estorban; jugadores, mobs y bloques
 * cayendo, sí.
 */
public final class Placement {
	/** El servidor admite un bloque más de alcance que el cliente. */
	public static final double SERVER_MARGIN = 1;

	public enum Result {
		PLACED,
		/** La cara pulsada abre algo (cofre, mesa, puerta) en vez de poner. */
		OPENS,
		NO_BLOCK,
		OUT_OF_REACH,
		NOT_REPLACEABLE,
		OBSTRUCTED
	}

	private Placement() {
	}

	/**
	 * `clicked` es el bloque pulsado y `replaced` el que hay en la casilla nueva (x, y, z). `opens` dice si el pulsado
	 * reacciona al clic. `range` es el alcance, con el margen si decide el servidor. `bodies`, las cajas que estorban,
	 * la propia incluida.
	 */
	public static Result check(boolean holdingBlock, BlockState clicked, boolean opens, BlockState replaced, int x, int y, int z,
		double eyeX, double eyeY, double eyeZ, double range, List<Box> bodies) {
		if (opens) return Result.OPENS;
		if (!holdingBlock || clicked.isAir()) return Result.NO_BLOCK;
		double dx = Math.max(Math.max(x - eyeX, eyeX - x - 1), 0);
		double dy = Math.max(Math.max(y - eyeY, eyeY - y - 1), 0);
		double dz = Math.max(Math.max(z - eyeZ, eyeZ - z - 1), 0);
		if (dx * dx + dy * dy + dz * dz >= range * range) return Result.OUT_OF_REACH;
		if (!replaced.canBeReplaced()) return Result.NOT_REPLACEABLE;
		Box cell = new Box(x, y, z, x + 1, y + 1, z + 1);
		return bodies.stream().anyMatch(cell::intersects) ? Result.OBSTRUCTED : Result.PLACED;
	}
}
