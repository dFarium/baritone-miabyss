package dev.benchclient.mixin;

import dev.benchclient.BenchClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Inject(method = "tick", at = @At("HEAD"))
	private void bench$before(CallbackInfo ci) {
		BenchClient.beforeTick((Minecraft) (Object) this);
	}

	@Inject(method = "tick", at = @At("RETURN"))
	private void bench$after(CallbackInfo ci) {
		BenchClient.afterTick((Minecraft) (Object) this);
	}
}
