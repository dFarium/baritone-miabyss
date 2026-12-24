package dev.benchclient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.util.Mth;

/** Camina con las teclas del juego sin tocar el giro, que está ocupado apuntando a los bloques. */
final class Walker {
	private Walker() {}

	/** Pulsa la combinación de teclas que más se acerca a la dirección pedida: hay ocho, así que el error máximo es de 22,5°. */
	static void towards(Minecraft mc, double x, double z) {
		double heading = Math.toDegrees(Math.atan2(-(x - mc.player.getX()), z - mc.player.getZ()));
		int step = Math.floorMod(Math.round(Mth.wrapDegrees((float) heading - mc.player.getYRot()) / 45f), 8);
		press(mc.options, step == 7 || step <= 1, step >= 3 && step <= 5, step >= 5, step >= 1 && step <= 3);
	}

	static void stop(Minecraft mc) {
		press(mc.options, false, false, false, false);
	}

	private static void press(Options options, boolean forward, boolean back, boolean left, boolean right) {
		options.keyUp.setDown(forward);
		options.keyDown.setDown(back);
		options.keyLeft.setDown(left);
		options.keyRight.setDown(right);
	}
}
