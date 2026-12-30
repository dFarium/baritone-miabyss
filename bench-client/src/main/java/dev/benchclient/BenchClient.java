package dev.benchclient;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class BenchClient implements ClientModInitializer {
	static final Logger LOGGER = LoggerFactory.getLogger("bench-client");

	/** Paquetes enviados al servidor desde el último tick registrado. */
	public static final AtomicInteger SENT = new AtomicInteger();

	/** El worker está bebiendo o comiendo: el juego no debe soltar el objeto. */
	public static boolean holdingUse;

	/** La entidad que causó el último daño propio, o −1; y el mensaje de la muerte, o null. */
	public static int hurtBy = -1;
	public static String died;

	static int takeHurtBy() {
		int taken = hurtBy;
		hurtBy = -1;
		return taken;
	}

	private static Control control;
	private static Run run;
	private static boolean ready;
	/** Solo sin runner y con `config/worker.json`. */
	private static Standalone standalone;

	public static Standalone standalone() {
		return standalone;
	}

	@Override
	public void onInitializeClient() {
		int port = Integer.getInteger("bench.control", 0);
		if (port == 0) {
			Path config = FabricLoader.getInstance().getConfigDir();
			if (Files.exists(config.resolve("worker.json"))) {
				standalone = new Standalone(config.resolve("worker.json"), config.resolve("worker-state.json"));
			}
			return;
		}
		try {
			control = new Control(port);
		} catch (IOException error) {
			throw new IllegalStateException("No hay runner en el puerto " + port, error);
		}
	}

	public static void beforeTick(Minecraft mc) {
		if (standalone != null) standalone.tick(mc);
		if (control == null) return;
		if (!ready && mc.player != null && mc.level != null) {
			ready = true;
			tune(mc);
			control.send(Control.message("ready"));
		}
		for (JsonObject message; (message = control.poll()) != null;) {
			switch (message.get("type").getAsString()) {
				case "run" -> {
					if (run != null) run.abort(mc);
					run = new Run(message, control);
				}
				case "abort" -> {
					if (run != null) run.abort(mc);
					run = null;
				}
				case "adelante", "repaso", "pausar", "reanudar", "visita" -> {
					if (run != null) run.order(message);
				}
				case "quit" -> {
					if (run != null) run.abort(mc);
					run = null;
					mc.stop();
				}
				default -> LOGGER.warn("Mensaje desconocido: {}", message);
			}
		}
		if (run != null) guard(mc, () -> run.before(mc));
	}

	static void tune(Minecraft mc) {
		// La ventana suele quedar en segundo plano: nada de esto debe frenar los ticks.
		mc.options.pauseOnLostFocus = false;
		mc.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
		mc.options.enableVsync().set(false);
		mc.options.framerateLimit().set(60);
		mc.options.renderDistance().set(2);
	}

	public static void afterTick(Minecraft mc) {
		if (run == null && standalone != null) standalone.afterTick(mc);
		if (run == null) return;
		guard(mc, () -> run.after(mc));
		if (run != null && run.finished()) run = null;
	}

	private static void guard(Minecraft mc, Runnable step) {
		try {
			step.run();
		} catch (Throwable error) {
			LOGGER.error("La corrida falló", error);
			run.abort(mc);
			run = null;
			JsonObject message = Control.message("error");
			message.addProperty("message", error.toString());
			control.send(message);
		}
	}
}
