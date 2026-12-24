package dev.benchclient;

import com.google.gson.JsonObject;
import dev.benchclient.core.Task;
import dev.benchclient.core.Worker;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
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
	/** Archivo de estado, o null si no se guarda. */
	private final Path saved;
	private final boolean resume;
	/** Avisos al runner. */
	private final Consumer<JsonObject> send;
	private SavedState written;
	/** Falta confirmar `pausar`. */
	private boolean confirmPause;

	WorkerController(LaneController lanes, Path saved, boolean resume, Consumer<JsonObject> send) {
		this.lanes = lanes;
		this.saved = saved;
		this.resume = resume;
		this.send = send;
		mine = new MineTask(mc, lanes);
		worker.add(mine);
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
				if (worker.has(Task.Priority.INVENTORY)) return;
				worker.add(new VisitTask(mc, lanes, message.get("x").getAsDouble(), message.get("z").getAsDouble(),
					() -> send.accept(Control.message("visitado"))));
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
		save();
	}

	private void save() {
		if (saved == null) return;
		SavedState state = mine.save();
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
		if (worker.current() != null) return "visita";
		return worker.paused() ? "pausa" : "sin objetivo";
	}

	@Override
	public int abandoned() {
		return lanes.abandoned();
	}

	@Override
	public boolean finished() {
		return lanes.finished();
	}

	@Override
	public void stop(Minecraft mc) {
		lanes.stop(mc);
		// Si se corta a medio traslado, Baritone seguiría andando.
		if (mc.player != null) Travel.halt(mc);
	}
}
