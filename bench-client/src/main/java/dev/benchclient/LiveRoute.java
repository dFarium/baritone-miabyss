package dev.benchclient;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.goals.GoalBlock;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.core.BlockPos;

/** Los caminos los hace Baritone, sin romper ni colocar nada. */
final class LiveRoute implements Game.Route {
	private final Minecraft mc;

	LiveRoute(Minecraft mc) {
		this.mc = mc;
	}

	@Override
	public void go(BlockPos goal, Integer maxFall) {
		configure();
		if (maxFall != null) BaritoneAPI.getSettings().maxFallHeightNoWater.value = maxFall;
		baritone().getCustomGoalProcess().setGoalAndPath(new GoalBlock(goal.getX(), goal.getY(), goal.getZ()));
	}

	@Override
	public void follow() {
		// Baritone se mueve solo: sustituye la entrada del jugador.
	}

	@Override
	public boolean active() {
		return baritone().getCustomGoalProcess().isActive() || baritone().getPathingBehavior().isPathing();
	}

	@Override
	public boolean idle() {
		return !active() && mc.player.input instanceof KeyboardInput;
	}

	@Override
	public void cancel() {
		baritone().getPathingBehavior().cancelEverything();
	}

	@Override
	public boolean pathing() {
		return baritone().getPathingBehavior().isPathing();
	}

	@Override
	public Object path() {
		return baritone().getPathingBehavior().getPath().orElse(null);
	}

	@Override
	public List<BlockPos> positions(Object path) {
		return ((IPath) path).positions().stream().map(p -> new BlockPos(p.getX(), p.getY(), p.getZ())).toList();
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
