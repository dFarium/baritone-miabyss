package dev.miningprobe.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.miningprobe.BlockTap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Solo anota por qué cambia un bloque; siempre ejecuta el método original tal cual. */
@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
	@Shadow @Final private BlockStatePredictionHandler blockStatePredictionHandler;

	@WrapMethod(method = "handleBlockChangedAck")
	private void miningProbe$ack(int sequence, Operation<Void> original) {
		BlockTap.Cause previous = BlockTap.enter(BlockTap.Cause.ACK);
		try {
			original.call(sequence);
		} finally {
			BlockTap.restore(previous);
		}
	}

	@WrapMethod(method = "setServerVerifiedBlockState")
	private void miningProbe$update(BlockPos pos, BlockState state, int flags, Operation<Void> original) {
		BlockTap.Cause previous = BlockTap.enter(BlockTap.Cause.UPDATE);
		try {
			original.call(pos, state, flags);
		} finally {
			BlockTap.restore(previous);
		}
	}

	@WrapMethod(method = "setBlock")
	private boolean miningProbe$local(BlockPos pos, BlockState state, int flags, int depth, Operation<Boolean> original) {
		BlockTap.Cause previous = BlockTap.enter(
			blockStatePredictionHandler.isPredicting() ? BlockTap.Cause.PREDICTION : BlockTap.Cause.LOCAL);
		try {
			return original.call(pos, state, flags, depth);
		} finally {
			BlockTap.restore(previous);
		}
	}
}
