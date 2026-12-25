package dev.benchclient.mixin;

import dev.benchclient.BenchClient;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
abstract class HudMixin {
	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void bench$status(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
		if (BenchClient.standalone() != null) BenchClient.standalone().draw(graphics);
	}
}
