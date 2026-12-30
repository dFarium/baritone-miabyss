package dev.benchclient.mixin;

import dev.benchclient.Recording;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Solo lee: los tres caminos por los que cambia un bloque en el cliente, para la grabación. */
@Mixin(ClientLevel.class)
public class ClientLevelMixin {
	@Unique
	private BlockState bench$predicted;
	@Unique
	private BlockState bench$server;
	@Unique
	private BlockState bench$synced;
	/** Dentro de los otros dos caminos, un `setBlock` no es una predicción. */
	@Unique
	private int bench$inner;

	@Inject(method = "setBlock", at = @At("HEAD"))
	private void bench$beforeSet(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> info) {
		if (bench$inner == 0) bench$predicted = ((ClientLevel) (Object) this).getBlockState(pos);
	}

	@Inject(method = "setBlock", at = @At("RETURN"))
	private void bench$afterSet(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> info) {
		if (bench$inner == 0) Recording.block(pos, bench$predicted, ((ClientLevel) (Object) this).getBlockState(pos), "prediccion");
	}

	@Inject(method = "setServerVerifiedBlockState", at = @At("HEAD"))
	private void bench$beforeServer(BlockPos pos, BlockState state, int flags, CallbackInfo info) {
		bench$server = ((ClientLevel) (Object) this).getBlockState(pos);
		bench$inner++;
	}

	@Inject(method = "setServerVerifiedBlockState", at = @At("RETURN"))
	private void bench$afterServer(BlockPos pos, BlockState state, int flags, CallbackInfo info) {
		bench$inner--;
		Recording.block(pos, bench$server, ((ClientLevel) (Object) this).getBlockState(pos), "servidor");
	}

	/** Al confirmar una secuencia se repone lo que dice el servidor: si difiere, deshizo la predicción. */
	@Inject(method = "syncBlockState", at = @At("HEAD"))
	private void bench$beforeSync(BlockPos pos, BlockState state, Vec3 position, CallbackInfo info) {
		bench$synced = ((ClientLevel) (Object) this).getBlockState(pos);
		bench$inner++;
	}

	@Inject(method = "syncBlockState", at = @At("RETURN"))
	private void bench$afterSync(BlockPos pos, BlockState state, Vec3 position, CallbackInfo info) {
		bench$inner--;
		Recording.block(pos, bench$synced, ((ClientLevel) (Object) this).getBlockState(pos), "rechazo");
	}
}
