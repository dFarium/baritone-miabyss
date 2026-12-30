package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.core.Task;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Worker;

/** La excavación como tarea: al soltarse recuerda dónde iba y al volver camina hasta allí antes de seguir. */
final class MineTask implements Task {
	/** El punto de trabajo se actualiza al alejarse esto del anterior: así el estado no se escribe en cada tick. */
	private final double MOVED;

	private final Game mc;
	private final LaneController lanes;
	/** Punto de trabajo; NaN hasta el primer tick. */
	private double x = Double.NaN;
	private double y;
	private double z;
	/** Vuelta al punto de trabajo, o null. */
	private Travel travel;
	/** Caída permitida hasta llegar por primera vez, o null. */
	private Integer maxFall;
	/** Parado por no quedar ningún pico servible. */
	private boolean stalled;
	/** Para la traza: ya estuvo en el sector, así que cualquier camino hasta él es una vuelta. */
	private boolean arrived;

	MineTask(Game mc, LaneController lanes) {
		Params params = mc.params();
		MOVED = params.real("MineTask.MOVED");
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
		return stalled ? "sin-pico" : travel != null ? "regresa" : lanes.activity(mc);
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
		// Sin pico se suelta aunque haya algo a medias: hay que poder ir a por otro.
		if (noPick()) return mc.player().onGround() && !lanes.striking();
		return travel != null ? mc.player().onGround() : lanes.canYield(mc);
	}

	@Override
	public Worker.State state() {
		if (stalled) return Worker.State.WAITING_FOR_OPERATOR;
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
			Trace.state(arrived ? Trace.Do.MUEVE_VUELTA : Trace.Do.MUEVE_SECTOR);
			if (!travel.tick(mc, lanes)) return;
			travel = null;
			maxFall = null;
			lanes.rewatch();
		}
		if (!lanes.striking() && noPick()) {
			if (!stalled) BenchClient.LOGGER.warn("Sin pico servible: la excavación espera");
			stalled = true;
			Trace.state(Trace.Do.ESPERA_OTRO);
			Walker.stop(mc);
			return;
		}
		if (stalled) {
			stalled = false;
			lanes.rewatch();
		}
		arrived = true;
		lanes.tick(mc);
		// En el aire no: a un punto de trabajo sin suelo no se puede volver.
		if (mc.player().onGround() && (Double.isNaN(x) || Math.hypot(mc.player().getX() - x, mc.player().getZ() - z) > MOVED
			|| Math.abs(mc.player().getY() - y) >= Travel.LEVEL)) mark();
	}

	private boolean noPick() {
		return !lanes.inspecting() && Miner.exhausted(mc.player());
	}

	@Override
	public void take() {
		Walker.stop(mc);
		stalled = false;
		double under = y - mc.player().getY();
		// Alguien abrió el hueco bajo sus pies: no hay camino a ese punto; el controlador sale de un salto.
		boolean sunk = under >= Travel.LEVEL && under < 1.01 && Math.hypot(mc.player().getX() - x, mc.player().getZ() - z) < 1;
		if (!sunk && !Double.isNaN(x) && (Math.hypot(mc.player().getX() - x, mc.player().getZ() - z) >= Travel.ARRIVE
			|| Math.abs(mc.player().getY() - y) >= Travel.LEVEL)) travel = new Travel(x, y, z, maxFall);
		else lanes.rewatch();
	}

	@Override
	public void release() {
		// A medio volver se conserva el punto al que iba.
		// Una emergencia lo suelta aunque esté cayendo: entonces vale el último punto pisado.
		if (travel == null && mc.player().onGround()) mark();
		travel = null;
		// Suelta las teclas y, ante una emergencia, también el bloque a medias.
		lanes.stop(mc);
	}

	@Override
	public boolean released() {
		return Travel.halt(mc);
	}

	private void mark() {
		x = mc.player().getX();
		y = mc.player().getY();
		z = mc.player().getZ();
	}
}
