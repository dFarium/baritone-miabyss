package dev.benchclient;

import com.google.gson.JsonObject;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Worker;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

/** El controlador propio dentro de un `Worker`: órdenes del runner y estado guardado. */
final class WorkerController implements Controller {
	/** Por debajo de esta velocidad horizontal el jugador está parado: recién entonces se confirma la pausa. */
	private static final double STILL = 0.003;

	private final Minecraft mc = Minecraft.getInstance();
	private final LaneController lanes;
	private final MineTask mine;
	private final Worker worker = new Worker();
	/** Null sin depósito. */
	private final DepositTask deposit;
	/** La última visita pedida, o null. */
	private VisitTask visit;
	/** Archivo de estado, o null si no se guarda. */
	private final Path saved;
	private final boolean resume;
	/** Avisos al runner. */
	private final Consumer<JsonObject> send;
	private SavedState written;
	/** Falta confirmar `pausar`. */
	private boolean confirmPause;

	WorkerController(LaneController lanes, DepositTask.Depot depot, Path saved, boolean resume, Consumer<JsonObject> send) {
		this.lanes = lanes;
		this.saved = saved;
		this.resume = resume;
		this.send = send;
		mine = new MineTask(mc, lanes);
		worker.add(mine);
		deposit = depot == null ? null : new DepositTask(mc, lanes, List.of(depot));
		if (deposit != null) {
			worker.add(deposit);
			lanes.afterSector(() -> deposit.request("sector"));
		}
	}

	/** Órdenes del runner; repetirlas no cambia nada. */
	void order(JsonObject message) {
		switch (message.get("type").getAsString()) {
			case "adelante" -> lanes.allow(message.get("pass").getAsInt());
			case "repaso" -> lanes.allowReview(message.get("pass").getAsInt());
			case "pausar" -> {
				worker.pause();
				confirmPause = true;
			}
			case "reanudar" -> {
				worker.resume();
				confirmPause = false;
				send.accept(Control.message("reanudado"));
			}
			case "visita" -> {
				if (visit != null && !visit.done()) return;
				// Sin `y`, el destino está en el piso en que va el jugador.
				double y = message.has("y") ? message.get("y").getAsDouble() : mc.player.getY();
				visit = new VisitTask(mc, lanes, message.get("x").getAsDouble(), y, message.get("z").getAsDouble(),
					() -> send.accept(Control.message("visitado")));
				worker.add(visit);
			}
			default -> throw new IllegalArgumentException("Orden desconocida: " + message);
		}
	}

	@Override
	public void start(Minecraft mc) {
		if (resume) {
			try {
				written = SavedState.read(saved);
			} catch (IOException error) {
				throw new UncheckedIOException("No se pudo leer el estado guardado", error);
			}
			mine.restore(written);
			if (deposit != null && written.deposit() != null) deposit.request(written.deposit());
		}
		lanes.start(mc);
	}

	@Override
	public void tick(Minecraft mc) {
		if (confirmPause && worker.state() == Worker.State.PAUSED && mc.player.onGround()
			&& mc.player.getDeltaMovement().horizontalDistance() < STILL) {
			confirmPause = false;
			JsonObject message = Control.message("pausado");
			message.addProperty("tNanos", System.nanoTime());
			send.accept(message);
		}
		worker.observe();
		worker.tick();
		if (worker.current() == null) Trace.state(worker.paused() ? Trace.Do.ESPERA_OTRO : Trace.Do.ESPERA_SECTOR);
		save();
	}

	private void save() {
		if (saved == null) return;
		SavedState state = mine.save(deposit == null ? null : deposit.pending());
		if (state.equals(written) || Double.isNaN(state.x())) return;
		try {
			state.write(saved);
			written = state;
		} catch (IOException error) {
			// Se reintenta en el tick siguiente.
			BenchClient.LOGGER.warn("No se pudo guardar el estado", error);
		}
	}

	@Override
	public String state() {
		return worker.state().name();
	}

	@Override
	public String activity(Minecraft mc) {
		if (worker.current() == mine) return mine.activity();
		if (deposit != null && worker.current() == deposit) return "deposito";
		if (worker.current() != null) return "visita";
		return worker.paused() ? "pausa" : "sin objetivo";
	}

	@Override
	public int abandoned() {
		return lanes.abandoned();
	}

	/** Con un depósito pendiente la corrida no ha terminado, aunque no quede nada que picar. */
	@Override
	public boolean finished() {
		return lanes.finished() && (deposit == null || deposit.pending() == null);
	}

	@Override
	public void annotate(JsonObject tick) {
		JsonObject note = deposit == null ? null : deposit.takeNote();
		if (note != null) tick.add("deposit", note);
	}

	@Override
	public void stop(Minecraft mc) {
		lanes.stop(mc);
		// Si se corta a medio traslado, Baritone seguiría andando.
		if (mc.player != null) {
			Travel.halt(mc);
			if (deposit != null) deposit.close();
		}
	}
}
