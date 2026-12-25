package dev.benchclient.mixin;

import dev.benchclient.BenchClient;
import dev.benchclient.Standalone;
import java.util.Arrays;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Añade la tecla antes de leer las opciones, para que se guarde y se pueda cambiar en los controles. Sin Fabric API. */
@Mixin(Options.class)
abstract class OptionsMixin {
	@Mutable @Shadow @Final public KeyMapping[] keyMappings;

	@Inject(method = "load", at = @At("HEAD"))
	private void bench$key(CallbackInfo ci) {
		Standalone standalone = BenchClient.standalone();
		if (standalone == null || Arrays.asList(keyMappings).contains(standalone.key())) return;
		keyMappings = Arrays.copyOf(keyMappings, keyMappings.length + 1);
		keyMappings[keyMappings.length - 1] = standalone.key();
	}
}
