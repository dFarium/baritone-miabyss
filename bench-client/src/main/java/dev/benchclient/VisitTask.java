package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.core.Task;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Worker;

/** Va a un punto ya despejado, se queda 2 s y termina: el ensayo de un viaje al depósito. */
final class VisitTask implements Task {
	private final int STAY_TICKS;

	private final Game mc;
	private final LaneController lanes;
	private final double x;
	private final double y;
	private final double z;
	private final Runnable onDone;
	/** Camino en curso; se pide de nuevo cada vez que la tarea toma el control. */
	private Travel travel;
	private boolean arrived;
	private int stayed;

	VisitTask(Game mc, LaneController lanes, double x, double y, double z, Runnable onDone) {
		Params params = mc.params();
		STAY_TICKS = params.integer("VisitTask.STAY_TICKS");
		this.y = y;
		this.mc = mc;
		this.lanes = lanes;
		this.x = x;
		this.z = z;
		this.onDone = onDone;
	}

	@Override
	public Priority priority() {
		return Priority.INVENTORY;
	}

	@Override
	public boolean wants() {
		return !done();
	}

	@Override
	public boolean canYield() {
		return mc.player().onGround();
	}

	@Override
	public Worker.State state() {
		return arrived ? Worker.State.WAITING : Worker.State.NAVIGATING;
	}

	@Override
	public void tick() {
		// La visita es el ensayo de un viaje al depósito.
		Trace.state(arrived ? Trace.Do.ESPERA_OTRO : Trace.Do.MUEVE_DEPOSITO);
		if (!arrived) {
			arrived = travel.tick(mc, lanes);
			return;
		}
		Walker.stop(mc);
		if (++stayed == STAY_TICKS) onDone.run();
	}

	@Override
	public void take() {
		Walker.stop(mc);
		travel = new Travel(x, y, z);
	}

	@Override
	public void release() {
		Walker.stop(mc);
	}

	@Override
	public boolean released() {
		return Travel.halt(mc);
	}

	@Override
	public boolean done() {
		return stayed >= STAY_TICKS;
	}
}
