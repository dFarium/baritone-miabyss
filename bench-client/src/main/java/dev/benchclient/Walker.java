package dev.benchclient;

import dev.benchclient.core.Trace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.util.Mth;

/** Camina con las teclas del juego. Mientras se rompe no toca el giro, que está ocupado apuntando a los bloques. */
final class Walker {
	private Walker() {}

	/** Pulsa la combinación de teclas que más se acerca a la dirección pedida: hay ocho, así que el error máximo es de 22,5°. */
	static void towards(Minecraft mc, double x, double z) {
		Trace.goal(x, mc.player.getY(), z);
		double heading = Math.toDegrees(Math.atan2(-(x - mc.player.getX()), z - mc.player.getZ()));
		int step = Math.floorMod(Math.round(Mth.wrapDegrees((float) heading - mc.player.getYRot()) / 45f), 8);
		press(mc.options, step == 7 || step <= 1, step >= 3 && step <= 5, step >= 5, step >= 1 && step <= 3);
	}

	/** Mira hacia el punto y corre. Solo para cuando no hay nada que romper, porque mueve el giro. */
	static void sprintTowards(Minecraft mc, double x, double z) {
		Trace.goal(x, mc.player.getY(), z);
		double heading = Math.toDegrees(Math.atan2(-(x - mc.player.getX()), z - mc.player.getZ()));
		mc.player.setYRot((float) heading);
		press(mc.options, true, false, false, false);
		mc.options.keySprint.setDown(true);
	}

	/** Un salto: la tecla se suelta en el siguiente `stop`. */
	static void jump(Minecraft mc) {
		mc.options.keyJump.setDown(true);
	}

	static void stop(Minecraft mc) {
		press(mc.options, false, false, false, false);
		mc.options.keySprint.setDown(false);
		mc.options.keyJump.setDown(false);
	}

	private static void press(Options options, boolean forward, boolean back, boolean left, boolean right) {
		options.keyUp.setDown(forward);
		options.keyDown.setDown(back);
		options.keyLeft.setDown(left);
		options.keyRight.setDown(right);
	}
}
