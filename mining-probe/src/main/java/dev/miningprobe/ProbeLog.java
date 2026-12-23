package dev.miningprobe;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Escribe eventos JSONL desde un hilo propio: ni el juego ni la red esperan al disco. */
public final class ProbeLog {
	public static final Logger LOGGER = LoggerFactory.getLogger("mining-probe");
	public static final int SCHEMA = 1;
	private static final int MAX_QUEUED = 200_000;
	private static final long MAX_BYTES = 500L * 1024 * 1024;
	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

	private static final LinkedBlockingQueue<JsonObject> QUEUE = new LinkedBlockingQueue<>(MAX_QUEUED);
	private static final AtomicInteger DROPPED = new AtomicInteger();
	private static final AtomicInteger FAILURES = new AtomicInteger();
	private static Thread writer;
	private static volatile boolean closing;
	/** Tick de cliente vigente; lo leen también los hilos de red. */
	static volatile long clientTick;

	private ProbeLog() {}

	public static JsonObject event(String type) {
		JsonObject event = new JsonObject();
		event.addProperty("type", type);
		event.addProperty("tNanos", System.nanoTime());
		event.addProperty("tick", clientTick);
		return event;
	}

	public static void write(JsonObject event) {
		ensureStarted();
		if (!QUEUE.offer(event)) DROPPED.incrementAndGet();
	}

	/** Un fallo del registro nunca debe afectar a la partida. */
	public static void guard(Runnable action) {
		try {
			action.run();
		} catch (Throwable error) {
			if (FAILURES.incrementAndGet() <= 20) LOGGER.warn("No se pudo registrar un evento", error);
		}
	}

	private static synchronized void ensureStarted() {
		if (writer != null) return;
		writer = new Thread(ProbeLog::run, "mining-probe-writer");
		writer.setDaemon(true);
		writer.start();
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			closing = true;
			try {
				writer.join(5_000);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		}, "mining-probe-close"));
	}

	private static void run() {
		String name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".jsonl";
		Path file = FabricLoader.getInstance().getGameDir().resolve("mining-probe").resolve(name);
		try {
			Files.createDirectories(file.getParent());
			try (BufferedWriter out = Files.newBufferedWriter(file)) {
				LOGGER.info("Registrando en {}", file);
				long bytes = 0;
				while (true) {
					JsonObject event = QUEUE.poll(500, TimeUnit.MILLISECONDS);
					if (event == null) {
						out.flush();
						if (closing) break;
						continue;
					}
					if (bytes > MAX_BYTES) {
						DROPPED.incrementAndGet();
						continue;
					}
					String line = GSON.toJson(event);
					out.write(line);
					out.write('\n');
					bytes += line.length() + 1;
				}
				JsonObject end = event("end");
				end.addProperty("dropped", DROPPED.get());
				end.addProperty("failures", FAILURES.get());
				out.write(GSON.toJson(end));
				out.write('\n');
			}
		} catch (IOException | InterruptedException error) {
			LOGGER.error("El registro se detuvo", error);
		}
	}
}
