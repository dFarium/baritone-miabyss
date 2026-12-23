package dev.miningprobe;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Cambios que el jugador ve en su mundo, con el motivo. Solo se usa desde el hilo del juego. */
public final class BlockTap {
	public enum Cause { LOCAL, PREDICTION, ACK, UPDATE }

	private static Cause cause = Cause.LOCAL;
	private static BlockPos predictedPos;
	private static BlockState predictedFrom;

	private BlockTap() {}

	/** El motivo exterior manda: al confirmar, el juego reutiliza internamente los demás métodos. */
	public static Cause enter(Cause next) {
		Cause previous = cause;
		if (previous == Cause.LOCAL) cause = next;
		return previous;
	}

	public static void restore(Cause previous) {
		cause = previous;
	}

	/** El juego predice la rotura antes de enviar el paquete: al enviarlo, el bloque ya se ve como aire. */
	static BlockState stateBeforeBreak(BlockPos pos, BlockState current) {
		return current.isAir() && pos.equals(predictedPos) ? predictedFrom : current;
	}

	public static void visible(BlockPos pos, BlockState from, BlockState to) {
		if (from == to) return;
		if (cause == Cause.PREDICTION) {
			predictedPos = pos.immutable();
			predictedFrom = from;
		}
		ProbeLog.guard(() -> {
			if (!Sampler.isNear(Vec3.atCenterOf(pos), 16)) return;
			JsonObject e = ProbeLog.event("blockVisible");
			e.add("pos", Describe.pos(pos));
			e.addProperty("from", Describe.state(from));
			e.addProperty("to", Describe.state(to));
			e.addProperty("cause", cause.name());
			ProbeLog.write(e);
		});
	}
}
