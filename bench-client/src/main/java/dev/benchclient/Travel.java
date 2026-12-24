package dev.benchclient;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.goals.GoalBlock;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Lleva al jugador a un punto del mismo piso: Baritone hasta la casilla, sin romper ni colocar nada, y `Walker` el
 * último trecho. Baritone solo tiene objetivo mientras la tarea activa llama aquí; mientras lo tiene, sustituye la
 * entrada del jugador y las teclas de `Walker` no hacen nada.
 */
final class Travel {
	/** A esta distancia del punto se da por llegado. */
	static final double ARRIVE = 0.4;
	/** Desde aquí sigue `Walker`: Baritone llega a una casilla, no a un punto exacto. */
	private static final double NEAR = 1.2;
	private static final int MAX_TICKS = 1200;

	private final double x;
	private final double z;
	private boolean asked;
	/** Baritone ya soltó el control: solo queda el ajuste final. */
	private boolean adjusting;
	private int ticks;

	Travel(double x, double z) {
		this.x = x;
		this.z = z;
	}

	/** Un tick de camino; devuelve true al llegar, ya sin teclas pulsadas. El ajuste final en X pasa por `safeX`. */
	boolean tick(Minecraft mc, LaneController lanes) {
		LocalPlayer player = mc.player;
		Walker.stop(mc);
		if (++ticks > MAX_TICKS) throw new IllegalStateException("No se llegó en 60 s a " + describe(player));
		double distance = Math.hypot(x - player.getX(), z - player.getZ());
		if (!adjusting) {
			if (distance < NEAR) {
				adjusting = halt(mc);
			} else if (!asked) {
				configure();
				baritone().getCustomGoalProcess().setGoalAndPath(new GoalBlock(Mth.floor(x), Mth.floor(player.getY() + 0.01), Mth.floor(z)));
				asked = true;
			} else if (!baritone().getCustomGoalProcess().isActive() && !baritone().getPathingBehavior().isPathing()) {
				throw new IllegalStateException("Baritone no encontró camino a " + describe(player));
			}
			if (!adjusting) return false;
		}
		if (distance < ARRIVE) return true;
		Walker.towards(mc, lanes.safeX(mc, x, z), z);
		return false;
	}

	/** Cancela lo que Baritone tenga en marcha. Devuelve true cuando ya no está en ruta y devolvió las teclas. */
	static boolean halt(Minecraft mc) {
		boolean idle = !baritone().getCustomGoalProcess().isActive() && !baritone().getPathingBehavior().isPathing()
			&& mc.player.input instanceof KeyboardInput;
		// A mitad de un movimiento puede negarse: se insiste en cada tick.
		if (!idle) baritone().getPathingBehavior().cancelEverything();
		return idle;
	}

	private String describe(LocalPlayer player) {
		return String.format(Locale.ROOT, "%.2f %.2f desde %.2f %.2f %.2f", x, z, player.getX(), player.getY(), player.getZ());
	}

	private static void configure() {
		Settings settings = BaritoneAPI.getSettings();
		settings.allSettings.forEach(Settings.Setting::reset);
		settings.allowBreak.value = false;
		settings.allowPlace.value = false;
		settings.allowInventory.value = false;
		settings.allowParkour.value = false;
		settings.chatControl.value = false;
		settings.logger.value = message -> {};
	}

	private static IBaritone baritone() {
		return BaritoneAPI.getProvider().getPrimaryBaritone();
	}
}
