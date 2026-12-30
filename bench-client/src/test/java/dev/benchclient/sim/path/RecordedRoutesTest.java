package dev.benchclient.sim.path;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.benchclient.sim.BlockWorld;
import dev.benchclient.sim.Keys;
import dev.benchclient.sim.Player;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;

/**
 * Repite con el buscador propio cada viaje de Baritone de una grabación (docs/20). Solo corre con la variable de entorno
 * `PATH_GRABACION` (ruta del `grabacion-Wn.jsonl.gz`); la tabla queda en `build/rutas-<nombre>.md`. Con `PATH_SERVIDOR`
 * (la grabación del servidor) las casillas que el worker no grabó se toman del mundo del servidor en ese momento, en otra tabla.
 */
class RecordedRoutesTest {
	/** Lo que hace `Travel` alrededor del buscador. */
	private static final double NEAR = 1.2, ARRIVE = 0.4, LEVEL = 0.6;

	private record Trip(int start, double[] to, double[] from, List<int[]> baritone, String outcome, int ticks, int computations) {
	}

	@Test
	void viajesDeLaGrabacion() throws IOException {
		String file = System.getenv("PATH_GRABACION");
		assumeTrue(file != null);
		List<JsonObject> lines = new ArrayList<>();
		try (var reader = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(Path.of(file))),
			StandardCharsets.UTF_8))) {
			for (String line; (line = reader.readLine()) != null;) {
				String head = line.substring(0, Math.min(line.length(), 16));
				if (head.contains("\"region\"") || head.contains("\"b\"") || head.contains("\"nav\"") || head.contains("\"t\",")
					|| line.contains("\"e+\"") || line.startsWith("{\"k\":\"e\"")) lines.add(JsonParser.parseString(line).getAsJsonObject());
			}
		}
		List<Trip> trips = trips(lines);
		List<JsonObject> server = server();
		StringBuilder table = new StringBuilder("| # | tick | desde → a | Baritone: resultado, bloques, ticks | nuestro: resultado, bloques, ticks |"
			+ " cálculos (B/n) | caída máx | consultas sin cargar |\n|---|---|---|---|---|---|---|---|\n");
		int compared = 0, theirTicks = 0, ourTicks = 0, arrived = 0, unloadedTotal = 0;
		double theirBlocks = 0, ourBlocks = 0;
		long expanded = 0, searches = 0;
		int number = 0;
		for (Trip trip : trips) {
			Replay replay = new Replay(lines, trip, server);
			String result = replay.run();
			Route first = replay.log.isEmpty() ? null : replay.log.getFirst().route();
			double length = first == null || !first.found() ? 0 : length(first.spots().stream().map(s -> new int[] {s.x(), s.y(), s.z()}).toList());
			double theirs = length(trip.baritone);
			int unloaded = replay.log.stream().mapToInt(c -> c.route().unloaded()).sum();
			unloadedTotal += unloaded;
			for (var computation : replay.log) {
				expanded += computation.route().expanded();
				searches++;
			}
			if (result.equals("llego")) arrived++;
			if (result.equals("llego") && "llego".equals(trip.outcome)) {
				compared++;
				theirTicks += trip.ticks;
				ourTicks += replay.ticks;
				theirBlocks += theirs;
				ourBlocks += length;
			}
			table.append(String.format(Locale.ROOT, "| %d | %d | %s → %s | %s, %.1f, %s | %s, %.1f, %d | %d/%d | %.0f | %d |%n", ++number, trip.start,
				point(trip.from), point(trip.to), trip.outcome == null ? "sin resultado" : trip.outcome, theirs,
				trip.outcome == null ? "–" : String.valueOf(trip.ticks), result, length, replay.ticks, trip.computations, replay.log.size(),
				replay.drop, unloaded));
		}
		table.append(String.format(Locale.ROOT, "%nViajes: %d; llegamos en %d. Con «llego» en los dos (%d): Baritone %d ticks y %.1f bloques;"
				+ " nuestro %d ticks y %.1f bloques.%nBúsquedas: %d, %d casillas abiertas de media. Consultas sin cargar: %d.%n",
			trips.size(), arrived, compared, theirTicks, theirBlocks, ourTicks, ourBlocks, searches, expanded / Math.max(searches, 1),
			unloadedTotal));
		String name = Path.of(file).getFileName().toString().replace(".jsonl.gz", "");
		Files.writeString(Path.of("build/rutas-" + name + (server.isEmpty() ? "" : "-con-servidor") + ".md"), table);
	}

	private static List<JsonObject> server() throws IOException {
		List<JsonObject> regions = new ArrayList<>();
		String file = System.getenv("PATH_SERVIDOR");
		if (file == null) return regions;
		long gt = 0;
		try (var reader = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(Path.of(file))),
			StandardCharsets.UTF_8))) {
			for (String line; (line = reader.readLine()) != null;) {
				if (line.startsWith("{\"k\":\"region\"") && line.contains("\"inicio\"")) regions.add(JsonParser.parseString(line).getAsJsonObject());
				if (line.startsWith("{\"k\":\"tick\"")) gt = JsonParser.parseString(line).getAsJsonObject().get("gt").getAsLong();
				if (line.startsWith("{\"k\":\"b\"")) {
					JsonObject change = JsonParser.parseString(line).getAsJsonObject();
					if (!change.has("gt")) change.addProperty("gt", gt);
					regions.add(change);
				}
			}
		}
		return regions;
	}

	private static String point(double[] p) {
		return String.format(Locale.ROOT, "%.1f %.0f %.1f", p[0], p[1], p[2]);
	}

	private static double length(List<int[]> nodes) {
		double length = 0;
		for (int i = 1; i < nodes.size(); i++) {
			int[] a = nodes.get(i - 1), b = nodes.get(i);
			length += Math.hypot(b[0] - a[0], b[2] - a[2]);
		}
		return length;
	}

	private static List<Trip> trips(List<JsonObject> lines) {
		List<Trip> trips = new ArrayList<>();
		JsonObject destination = null;
		List<int[]> path = new ArrayList<>();
		int computations = 0;
		for (JsonObject line : lines) {
			if (!line.get("k").getAsString().equals("nav")) continue;
			switch (line.get("ev").getAsString()) {
				case "destino" -> {
					if (destination != null) trips.add(trip(destination, path, null, 0, computations));
					destination = line;
					path = new ArrayList<>();
					computations = 0;
				}
				case "camino" -> {
					computations++;
					if (path.isEmpty()) {
						for (var node : line.getAsJsonArray("puntos")) {
							JsonArray at = node.getAsJsonArray();
							path.add(new int[] {at.get(0).getAsInt(), at.get(1).getAsInt(), at.get(2).getAsInt()});
						}
					}
				}
				case "resultado" -> {
					if (destination != null) {
						trips.add(trip(destination, path, line.get("resultado").getAsString(), line.get("ticks").getAsInt(), computations));
						destination = null;
					}
				}
				default -> {
				}
			}
		}
		if (destination != null) trips.add(trip(destination, path, null, 0, computations));
		return trips;
	}

	private static Trip trip(JsonObject destination, List<int[]> path, String outcome, int ticks, int computations) {
		return new Trip(destination.get("t").getAsInt(), triple(destination.getAsJsonArray("a")), triple(destination.getAsJsonArray("desde")),
			path, outcome, ticks, computations);
	}

	private static double[] triple(JsonArray at) {
		return new double[] {at.get(0).getAsDouble(), at.get(1).getAsDouble(), at.get(2).getAsDouble()};
	}

	/** El mundo de la grabación hasta el viaje, y el viaje simulado mientras el mundo sigue cambiando como se grabó. */
	private static final class Replay implements Body {
		private final List<JsonObject> lines;
		private final Trip trip;
		private final BlockWorld world;
		private final Player player;
		private final Map<Integer, double[]> players = new LinkedHashMap<>();
		private final Map<String, Object> state = new LinkedHashMap<>();
		final List<PathFollower.Computation> log = new ArrayList<>();
		private final PathFollower follower;
		private final List<JsonObject> server;
		private int read;
		private Keys keys = Keys.NONE;
		private float yaw;
		int ticks;
		double drop;

		Replay(List<JsonObject> lines, Trip trip, List<JsonObject> server) {
			this.lines = lines;
			this.trip = trip;
			int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
			for (JsonObject line : lines) {
				if (!line.get("k").getAsString().equals("region")) continue;
				for (int i = 0; i < 3; i++) {
					min[i] = Math.min(min[i], line.getAsJsonArray("min").get(i).getAsInt());
					max[i] = Math.max(max[i], line.getAsJsonArray("max").get(i).getAsInt());
				}
			}
			world = new BlockWorld(min[0], min[1], min[2], max[0], max[1], max[2]);
			// El fondo del servidor va antes: lo que grabó el worker lo pisa.
			for (JsonObject line : server) if (line.get("k").getAsString().equals("region")) region(line);
			this.server = server;
			player = new Player(world);
			follower = new PathFollower(new EngineTerrain(world), this, log::add);
		}

		String run() {
			// Con lo del propio tick: la primera región de la zona puede llegar a la vez que el primer viaje.
			apply(trip.start);
			// Lo que cambió el servidor hasta ese momento, también lo que este worker no veía; se cruza por tiempo de juego.
			long now = ((Double) state.get("gt")).longValue();
			for (JsonObject line : server) {
				if (line.get("k").getAsString().equals("b") && line.get("gt").getAsLong() <= now) block(line);
			}
			JsonArray speed = (JsonArray) state.get("vel");
			player.reset(trip.from[0], trip.from[1], trip.from[2], speed.get(0).getAsDouble(), speed.get(1).getAsDouble(),
				speed.get(2).getAsDouble(), Boolean.TRUE.equals(state.get("suelo")), false, false);
			player.food = ((Double) state.get("comida")).intValue();
			yaw = ((Double) state.get("yaw")).floatValue();
			double[] to = trip.to;
			follower.go(new Spot(floor(to[0]), floor(to[1] + 0.01), floor(to[2])), null);
			boolean adjusting = false;
			double peak = player.y;
			player.tick(Keys.NONE, yaw);
			for (ticks = 2; ticks <= 1200; ticks++) {
				apply(trip.start + ticks - 1);
				keys = Keys.NONE;
				double distance = Math.hypot(to[0] - player.x, to[2] - player.z);
				if (!adjusting) {
					follower.follow();
					if (distance < NEAR && player.onGround && Math.abs(to[1] - player.y) < LEVEL) {
						if (follower.idle()) adjusting = true;
						else follower.cancel();
					} else if (player.onGround && !follower.active()) {
						return "sin camino: " + follower.failure();
					}
				}
				if (adjusting) {
					if (distance < ARRIVE) return "llego";
					keys = walker();
				}
				player.tick(keys, yaw);
				if (player.onGround) {
					drop = Math.max(drop, peak - player.y);
					peak = player.y;
				} else {
					peak = Math.max(peak, player.y);
				}
			}
			return "tiempo agotado";
		}

		/** `Walker.towards`: la combinación de teclas más cercana, sin tocar el giro. */
		private Keys walker() {
			double heading = Math.toDegrees(Math.atan2(-(trip.to[0] - player.x), trip.to[2] - player.z));
			double turn = ((heading - yaw) % 360 + 540) % 360 - 180;
			int step = Math.floorMod(Math.round((float) turn / 45f), 8);
			return new Keys(step == 7 || step <= 1, step >= 3 && step <= 5, step >= 5, step >= 1 && step <= 3, false, false);
		}

		/** Aplica las líneas hasta ese tick: bloques, estado del jugador y los demás. */
		private void apply(int tick) {
			for (; read < lines.size(); read++) {
				JsonObject line = lines.get(read);
				if (line.get("t").getAsInt() > tick) return;
				switch (line.get("k").getAsString()) {
					case "region" -> region(line);
					case "b" -> block(line);
					case "t" -> {
						if (line.has("gt")) state.put("gt", line.get("gt").getAsDouble());
						if (line.has("vel")) state.put("vel", line.getAsJsonArray("vel"));
						if (line.has("suelo")) state.put("suelo", line.get("suelo").getAsBoolean());
						if (line.has("comida")) state.put("comida", line.get("comida").getAsDouble());
						if (line.has("yaw")) state.put("yaw", line.get("yaw").getAsDouble());
					}
					case "e+", "e" -> {
						int id = line.get("id").getAsInt();
						boolean isPlayer = line.has("tipo") && line.get("tipo").getAsString().equals("minecraft:player");
						if ((isPlayer || players.containsKey(id)) && line.has("pos")) players.put(id, triple(line.getAsJsonArray("pos")));
					}
					default -> {
					}
				}
			}
		}

		private void block(JsonObject line) {
			JsonArray p = line.getAsJsonArray("p");
			world.set(p.get(0).getAsInt(), p.get(1).getAsInt(), p.get(2).getAsInt(), line.get("a").getAsString());
		}

		private void region(JsonObject line) {
			JsonArray min = line.getAsJsonArray("min"), max = line.getAsJsonArray("max"), palette = line.getAsJsonArray("pal");
			int x0 = min.get(0).getAsInt(), y0 = min.get(1).getAsInt(), z0 = min.get(2).getAsInt();
			int width = max.get(0).getAsInt() - x0 + 1, depth = max.get(2).getAsInt() - z0 + 1;
			int at = 0;
			for (var run : line.getAsJsonArray("rle")) {
				String block = palette.get(run.getAsJsonArray().get(0).getAsInt()).getAsString();
				for (int i = run.getAsJsonArray().get(1).getAsInt(); i > 0; i--, at++) {
					world.set(x0 + at % width, y0 + at / (width * depth), z0 + at / width % depth, block);
				}
			}
		}

		private static int floor(double value) {
			return (int) Math.floor(value);
		}

		@Override public double x() { return player.x; }
		@Override public double y() { return player.y; }
		@Override public double z() { return player.z; }
		@Override public double vx() { return player.vx; }
		@Override public double vz() { return player.vz; }
		@Override public boolean onGround() { return player.onGround; }
		@Override public float yaw() { return yaw; }
		@Override public List<double[]> others() { return List.copyOf(players.values()); }

		@Override
		public void drive(Keys keys, float yaw) {
			this.keys = keys;
			this.yaw = yaw;
		}

		@Override
		public void openDoor(Spot door) {
			for (int y = door.y() - 1; y <= door.y() + 1; y++) {
				String block = world.state(door.x(), y, door.z());
				if (block.contains("_door[")) world.set(door.x(), y, door.z(), block.replace("open=false", "open=true"));
			}
		}
	}
}
