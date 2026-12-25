package dev.benchclient.mixin;

import dev.benchclient.BenchClient;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sin la tecla de usar pulsada el juego suelta el objeto; mientras el worker bebe o come, no. */
@Mixin(MultiPlayerGameMode.class)
abstract class UseItemMixin {
	@Inject(method = "releaseUsingItem", at = @At("HEAD"), cancellable = true)
	private void bench$keepUsing(Player player, CallbackInfo ci) {
		if (BenchClient.holdingUse) ci.cancel();
	}
}
