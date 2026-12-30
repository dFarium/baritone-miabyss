package dev.benchclient;

import java.util.List;
import net.minecraft.core.BlockPos;

/** Camino en línea recta corriendo, para un depósito despejado. No es Baritone: no rodea nada ni tarda en calcular. */
final class SimStraightRoute implements Game.Route {
	private final Game game;
	private BlockPos goal;

	SimStraightRoute(Game game) {
		this.game = game;
	}

	@Override
	public void go(BlockPos target, Integer maxFall) {
		goal = target;
	}

	@Override
	public void follow() {
		if (goal != null) Walker.sprintTowards(game, goal.getX() + 0.5, goal.getZ() + 0.5);
	}

	@Override
	public boolean active() {
		return goal != null;
	}

	@Override
	public boolean idle() {
		return goal == null;
	}

	@Override
	public void cancel() {
		goal = null;
	}

	@Override
	public boolean pathing() {
		return goal != null;
	}

	@Override
	public Object path() {
		return goal;
	}

	@Override
	public List<BlockPos> positions(Object path) {
		return List.of();
	}
}
