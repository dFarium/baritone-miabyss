package dev.benchclient;

import dev.benchclient.core.Task;
import dev.benchclient.core.Worker;
import net.minecraft.client.Minecraft;

/** La excavación como tarea: al soltarse recuerda dónde iba y al volver camina hasta allí antes de seguir. */
final class MineTask implements Task {
	/** El punto de trabajo se actualiza al alejarse esto del anterior: así el estado no se escribe en cada tick. */
	private static final double MOVED = 0.4;

	private final Minecraft mc;
	private final LaneController lanes;
	/** Punto de trabajo; NaN hasta el primer tick. */
	private double x = Double.NaN;
	private double y;
	private double z;
	/** Vuelta al punto de trabajo, o null. */
	private Travel travel;
	/** Caída permitida hasta llegar por primera vez, o null. */
	private Integer maxFall;

	MineTask(Minecraft mc, LaneController lanes) {
		this.mc = mc;
		this.lanes = lanes;
	}

	void restore(SavedState saved) {
		lanes.restore(saved);
		x = saved.x();
		y = saved.y();
		z = saved.z();
	}

	/** Antes de empezar: hasta dónde ir andando, y cuánto se puede caer en ese viaje (null: lo normal). */
	void startAt(double x, double y, double z, Integer maxFall) {
		this.maxFall = maxFall;
		this.x = x;
		this.y = y;
		this.z = z;
	}

	SavedState save(String deposit) {
		return lanes.save(x, y, z, deposit);
	}

	String activity() {
		return travel != null ? "regresa" : lanes.activity(mc);
	}

	@Override
	public Priority priority() {
		return Priority.MINING;
	}

	@Override
	public boolean wants() {
		return !lanes.finished();
	}

	@Override
	public boolean canYield() {
		return travel != null ? mc.player.onGround() : lanes.canYield(mc);
	}

	@Override
	public Worker.State state() {
		if (travel != null) return Worker.State.NAVIGATING;
		if (lanes.needsStone()) return Worker.State.WAITING_FOR_OPERATOR;
		return lanes.waitingOrder() ? Worker.State.WAITING : Worker.State.MINING;
	}

	@Override
	public void observe() {
		lanes.observe(mc);
	}

	@Override
	public void tick() {
		if (travel != null) {
			if (!travel.tick(mc, lanes)) return;
			travel = null;
			maxFall = null;
			lanes.rewatch();
		}
		lanes.tick(mc);
		if (Double.isNaN(x) || Math.hypot(mc.player.getX() - x, mc.player.getZ() - z) > MOVED) mark();
	}

	@Override
	public void take() {
		Walker.stop(mc);
		if (!Double.isNaN(x) && (Math.hypot(mc.player.getX() - x, mc.player.getZ() - z) >= Travel.ARRIVE
			|| Math.abs(mc.player.getY() - y) >= Travel.LEVEL)) travel = new Travel(x, y, z, maxFall);
		else lanes.rewatch();
	}

	@Override
	public void release() {
		// A medio volver se conserva el punto al que iba.
		if (travel == null) mark();
		travel = null;
		// Suelta las teclas y, ante una emergencia, también el bloque a medias.
		lanes.stop(mc);
	}

	@Override
	public boolean released() {
		return Travel.halt(mc);
	}

	private void mark() {
		x = mc.player.getX();
		y = mc.player.getY();
		z = mc.player.getZ();
	}
}
