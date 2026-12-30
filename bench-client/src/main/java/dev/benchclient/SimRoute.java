package dev.benchclient;

import java.util.List;
import net.minecraft.core.BlockPos;

/** Sustituto provisional. */
final class SimRoute implements Game.Route {
	SimRoute(Game game) {
	}

	@Override
	public void go(BlockPos goal, Integer maxFall) {
		throw new UnsupportedOperationException("no simulado: rutas");
	}

	@Override
	public void follow() {
	}

	@Override
	public boolean active() {
		return false;
	}

	@Override
	public boolean idle() {
		return true;
	}

	@Override
	public void cancel() {
	}

	@Override
	public boolean pathing() {
		return false;
	}

	@Override
	public Object path() {
		return null;
	}

	@Override
	public List<BlockPos> positions(Object path) {
		return List.of();
	}
}
