package dev.benchclient.sim;

import com.google.gson.JsonObject;
import dev.benchclient.core.AssignedWork;
import dev.benchclient.core.Link;
import dev.benchclient.core.Outbox;
import dev.benchclient.core.Vitals;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Worker sin juego: `Link`, `Outbox` y `AssignedWork` de verdad con una excavación simulada sobre un terreno
 * guardado en archivos. Lo lanzan las pruebas del orquestador (ModTests.cs), que leen su salida línea a línea.
 * Termina cuando se cierra su entrada.
 */
public final class SimMain {
	private static final int TICK_MILLIS = 50;
	private static final int VERIFY_TICKS = 4;

	private final Path terrain;
	private final Link link;
	private final AssignedWork work;
	private final double secondsPerSector;
	/** El sector que se está excavando, o null. */
	private AssignedWork.Assignment digging;
	/** Mientras se excava un sector, nadie más puede tener su cerrojo. */
	private FileChannel channel;
	private int ticks;
	private double maxBlocksPerSecond;

	private SimMain(String server, Path tokenFile, Path state, Path terrain, double secondsPerSector) throws IOException {
		this.terrain = terrain;
		this.secondsPerSector = secondsPerSector;
		Files.createDirectories(terrain);
		Outbox outbox = new Outbox(state);
		link = new Link(server, Files.readString(tokenFile).strip(), "sim", outbox, System::nanoTime,
			new Link.Timing(3_000, 9_000, 200, 1_000), text -> print("LOG " + text));
		work = new AssignedWork(new AssignedWork.Port() {
			@Override
			public void send(String type, JsonObject body, Long assignment, Integer generation) {
				link.send(type, body, assignment, generation);
				if (!type.equals("TaskProgress") && !type.equals("WorkerStateChanged")) {
					print("SEND " + type + " " + (assignment == null ? 0 : assignment));
				}
			}

			@Override
			public void holding(Long assignment, Integer generation) {
				link.holding(assignment, generation);
			}

			@Override
			public Long confirmedNanos() {
				return link.confirmedNanos();
			}
		}, System::nanoTime);
	}

	public static void main(String[] args) throws Exception {
		Thread input = new Thread(() -> {
			try {
				while (System.in.read() >= 0) {}
			} catch (IOException error) {
				// Igual que un cierre.
			}
			System.exit(0);
		});
		input.setDaemon(true);
		input.start();
		new SimMain(args[0], Path.of(args[1]), Path.of(args[2]), Path.of(args[3]), Double.parseDouble(args[4])).run();
	}

	private void run() throws Exception {
		link.status(new Vitals(1, 2, 3, 20, 18, 30, 0, null, 3, 32, null).json());
		link.start();
		while (work.fatal() == null) {
			tick();
			Thread.sleep(TICK_MILLIS);
		}
		print("FATAL " + work.fatal());
		link.close();
	}

	private void tick() throws IOException {
		for (Link.Event event; (event = link.poll()) != null;) {
			switch (event) {
				case Link.Event.Welcome welcome -> print("WELCOME");
				case Link.Event.Rejected rejected -> print("REJECTED " + rejected.type() + " " + rejected.reason());
				default -> {}
			}
			work.receive(event);
		}
		// Como en el juego: solo está quieto si en el tick anterior ya no excavaba.
		work.update(digging == null);
		AssignedWork.Assignment given = work.assignment();
		if (work.config() != null && work.maxBlocksPerSecond() != maxBlocksPerSecond) {
			maxBlocksPerSecond = work.maxBlocksPerSecond();
			print("CONFIG " + maxBlocksPerSecond);
		}
		if (digging != null && (given == null || given.id() != digging.id() || work.paused())) stopDigging();
		if (digging == null && given != null && !work.paused()) startDigging(given);
		if (digging != null) dig();
	}

	private void startDigging(AssignedWork.Assignment given) throws IOException {
		String sector = "sector-" + given.layer() + "-" + given.ix() + "-" + given.iz();
		channel = FileChannel.open(terrain.resolve(sector + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
		FileLock lock = channel.tryLock();
		if (lock == null) print("CONFLICT " + sector);
		digging = given;
		ticks = 0;
		print("DIG_START " + given.id() + " " + given.kind() + " " + given.layer() + " " + given.ix() + " " + given.iz());
	}

	private void stopDigging() throws IOException {
		print("DIG_STOP " + digging.id());
		release();
	}

	private void release() throws IOException {
		channel.close();
		digging = null;
	}

	private void dig() throws IOException {
		AssignedWork.Box box = digging.box();
		int total = (box.maxX() - box.minX() + 1) * (box.maxY() - box.minY() + 1) * (box.maxZ() - box.minZ() + 1);
		Path file = terrain.resolve("sector-" + digging.layer() + "-" + digging.ix() + "-" + digging.iz());
		int left = Files.exists(file) ? Integer.parseInt(Files.readString(file)) : total;
		ticks++;
		if (digging.verify()) {
			if (ticks < VERIFY_TICKS) return;
			finish(0, left == 0);
			return;
		}
		left = Math.max(0, left - (int) Math.ceil(total * TICK_MILLIS / 1000.0 / secondsPerSector));
		try {
			Files.writeString(file, Integer.toString(left));
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
		if (left == 0) finish(total, null);
		else work.progress(total - left, box.minX(), box.minY(), box.minZ());
	}

	private void finish(int blocks, Boolean clean) throws IOException {
		long id = digging.id();
		work.completed(blocks, clean);
		release();
		print("COMPLETED " + id);
	}

	private static synchronized void print(String line) {
		System.out.println(line);
		System.out.flush();
	}
}
