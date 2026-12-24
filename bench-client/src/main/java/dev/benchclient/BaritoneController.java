package dev.benchclient;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.utils.input.Input;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** `clearArea` de Baritone, con los ajustes por defecto o con los que mejor deberían rendir sin escribir código. */
final class BaritoneController implements Controller {
	private final Area area;
	private final boolean tuned;

	BaritoneController(Area area, boolean tuned) {
		this.area = area;
		this.tuned = tuned;
	}

	@Override
	public void start(Minecraft mc) {
		Settings settings = BaritoneAPI.getSettings();
		settings.allSettings.forEach(Settings.Setting::reset);
		if (tuned) {
			settings.buildInLayers.value = true;
			settings.layerOrder.value = true;
			settings.layerHeight.value = 3;
			settings.blockBreakSpeed.value = 1;
		}
		baritone().getBuilderProcess().clearArea(new BlockPos(area.minX(), area.minY(), area.minZ()),
			new BlockPos(area.maxX(), area.maxY(), area.maxZ()));
	}

	/** Baritone actúa por su cuenta dentro del tick. */
	@Override
	public void tick(Minecraft mc) {}

	@Override
	public String activity(Minecraft mc) {
		if (!baritone().getBuilderProcess().isActive()) return "inactivo";
		if (baritone().getBuilderProcess().isPaused()) return "pausado";
		// Baritone oculta al juego que está picando, así que se mira el clic que ordena.
		if (baritone().getInputOverrideHandler().isInputForcedDown(Input.CLICK_LEFT)) return "pica";
		return baritone().getPathingBehavior().isPathing() ? "avanza" : "apunta";
	}

	@Override
	public void stop(Minecraft mc) {
		baritone().getPathingBehavior().cancelEverything();
	}

	private static IBaritone baritone() {
		return BaritoneAPI.getProvider().getPrimaryBaritone();
	}
}
