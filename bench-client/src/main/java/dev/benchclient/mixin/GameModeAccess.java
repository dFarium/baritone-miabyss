package dev.benchclient.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MultiPlayerGameMode.class)
public interface GameModeAccess {
	@Accessor("destroyBlockPos")
	net.minecraft.core.BlockPos bench$destroyBlockPos();

	@Accessor("destroyProgress")
	float bench$destroyProgress();

	@Accessor("isDestroying")
	void bench$setDestroying(boolean destroying);

	@Accessor("destroyDelay")
	void bench$setDestroyDelay(int ticks);

	@Invoker("ensureHasSentCarriedItem")
	void bench$sendCarriedItem();
}
