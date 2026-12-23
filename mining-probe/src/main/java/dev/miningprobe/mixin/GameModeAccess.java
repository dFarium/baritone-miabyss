package dev.miningprobe.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MultiPlayerGameMode.class)
public interface GameModeAccess {
	@Accessor("destroyProgress") float miningProbe$destroyProgress();
	@Accessor("destroyDelay") int miningProbe$destroyDelay();
}
