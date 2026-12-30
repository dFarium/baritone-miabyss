package dev.benchclient.core;

import com.google.gson.JsonObject;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Escribe `grabacion-Wn.jsonl` desde un hilo propio (docs/20-grabacion.md). Quien anota nunca espera: con la cola llena
 * la línea se cuenta y se avisa con `perdidos`. La línea entregada no se vuelve a modificar.
 */
public final class Recorder implements AutoCloseable {
	/** Varios minutos de juego: solo se llena si el disco se atasca. */
	public static final int CAPACITY = 1 << 16;
	private static final long FLUSH_NANOS = 1_000_000_000L;

	private final BlockingQueue<JsonObject> queue;
	private final AtomicLong lost = new AtomicLong();
	private final Consumer<String> log;
	private final Thread thread;
	private final Thread hook;
	private BufferedWriter writer;
	private volatile boolean closed;
	/** El tick del escritor, para las líneas que llegan de otros hilos. */
	private volatile int tick;

	public Recorder(Path file, int capacity, Consumer<String> log) throws IOException {
		this.log = log;
		queue = new ArrayBlockingQueue<>(capacity);
		Files.createDirectories(file.toAbsolutePath().getParent());
		writer = Files.newBufferedWriter(file);
		thread = new Thread(this::run, "grabacion");
		thread.setDaemon(true);
		thread.start();
		// Si el juego se cierra sin que nadie avise, lo encolado no se pierde.
		hook = new Thread(this::finish, "grabacion-cierre");
		Runtime.getRuntime().addShutdownHook(hook);
	}

	public void tick(int value) {
		tick = value;
	}

	public int tick() {
		return tick;
	}

	/** Una línea de clase `k` en el tick en curso; se rellena y se entrega con `add`. */
	public JsonObject line(String k) {
		JsonObject line = new JsonObject();
		line.addProperty("k", k);
		line.addProperty("t", tick);
		return line;
	}

	public void add(JsonObject line) {
		if (closed) return;
		report();
		if (!queue.offer(line)) lost.incrementAndGet();
	}

	private void report() {
		long count = lost.get();
		if (count == 0 || queue.remainingCapacity() < 2) return;
		JsonObject line = line("perdidos");
		line.addProperty("n", count);
		if (queue.offer(line)) lost.addAndGet(-count);
	}

	private void run() {
		long flushed = System.nanoTime();
		try {
			while (!closed || !queue.isEmpty()) {
				JsonObject line = queue.poll(100, TimeUnit.MILLISECONDS);
				if (line != null) write(line);
				if (System.nanoTime() - flushed >= FLUSH_NANOS) {
					writer.flush();
					flushed = System.nanoTime();
				}
			}
			long count = lost.getAndSet(0);
			if (count > 0) {
				JsonObject line = line("perdidos");
				line.addProperty("n", count);
				write(line);
			}
			writer.close();
		} catch (IOException error) {
			closed = true;
			log.accept("No se pudo escribir la grabación: " + error);
		} catch (InterruptedException error) {
			Thread.currentThread().interrupt();
		}
	}

	private void write(JsonObject line) throws IOException {
		writer.write(line.toString());
		writer.write('\n');
	}

	private void finish() {
		closed = true;
		try {
			thread.join(5_000);
		} catch (InterruptedException error) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public void close() {
		finish();
		try {
			Runtime.getRuntime().removeShutdownHook(hook);
		} catch (IllegalStateException error) {
			// Ya se está cerrando el juego.
		}
	}
}
