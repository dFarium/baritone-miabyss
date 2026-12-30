package dev.benchclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.sim.tool.Recorded;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Los viajes `mueve-sector` de una corrida grabada, hechos en el simulador con `Travel` y los caminos propios, frente a
 * lo que tardó Baritone. Van aparte de la comparación del sector: cada viaje parte del estado grabado.
 */
final class TripSim {
	private static final int LIMIT = 3_000;

	private record Trip(int tick, long time, JsonObject state, double[] to, String outcome, int ticks) {
	}

	private final List<JsonObject> worker;
	private final List<JsonObject> server;
	private final String name;
	private final int roundTrip;
	/** Tiempo de juego de cada tick del servidor. */
	private final TreeMap<Integer, Long> times = new TreeMap<>();

	private TripSim(Path run, String name, int roundTrip) {
		this.name = name;
		this.roundTrip = roundTrip;
		worker = Recorded.lines(run.resolve("grabacion-" + name + ".jsonl.gz"));
		server = Recorded.lines(run.resolve("grabacion-servidor.jsonl.gz"));
		for (JsonObject line : server) {
			if (line.get("k").getAsString().equals("tick")) times.put(line.get("t").getAsInt(), line.get("gt").getAsLong());
		}
	}

	static String report(Path run, String name, int roundTrip) {
		return new TripSim(run, name, roundTrip).report();
	}

	/** Los viajes pedidos estando en `mueve-sector`, cada uno con el estado al terminar el tick anterior. */
	private List<Trip> trips() {
		List<Trip> trips = new ArrayList<>();
		JsonObject now = new JsonObject(), destination = null, state = null;
		// Qué hacía el worker en el tick del destino: su línea `t` llega después que la de `nav`.
		Boolean moving = null;
		long time = 0;
		for (JsonObject line : worker) {
			String kind = line.get("k").getAsString();
			if (kind.equals("t")) {
				line.entrySet().forEach(entry -> now.add(entry.getKey(), entry.getValue()));
				if (moving == null) moving = "mueve-sector".equals(now.get("do").getAsString());
				continue;
			}
			if (!kind.equals("nav")) continue;
			String event = line.get("ev").getAsString();
			if (event.equals("destino")) {
				if (destination != null && Boolean.TRUE.equals(moving)) trips.add(trip(destination, state, time, null, 0));
				destination = line;
				state = now.deepCopy();
				moving = null;
				time = now.get("gt").getAsLong();
			} else if (event.equals("resultado") && destination != null) {
				if (Boolean.TRUE.equals(moving)) trips.add(trip(destination, state, time, line.get("resultado").getAsString(), line.get("ticks").getAsInt()));
				destination = null;
			}
		}
		if (destination != null && Boolean.TRUE.equals(moving)) trips.add(trip(destination, state, time, null, 0));
		return trips;
	}

	private static Trip trip(JsonObject destination, JsonObject state, long time, String outcome, int ticks) {
		return new Trip(destination.get("t").getAsInt(), time, state, Recorded.vector(destination.get("a")), outcome, ticks);
	}

	/** El mundo del servidor en ese momento; los cambios posteriores quedan en `later`, por tick desde ahí. */
	private SimWorld world(long at, TreeMap<Integer, List<SimGame.Change>> later) {
		SimWorld world = null;
		for (JsonObject line : server) {
			String kind = line.get("k").getAsString();
			if (world == null && kind.equals("region") && line.get("fase").getAsString().equals("inicio")) {
				world = region(line);
			} else if (world != null && kind.equals("b")) {
				int[] p = Recorded.block(line.get("p"));
				BlockPos pos = new BlockPos(p[0], p[1], p[2]);
				BlockState to = SimWorld.parse(line.get("a").getAsString());
				long time = times.getOrDefault(line.get("t").getAsInt(), at);
				if (time <= at) world.set(pos, to);
				else later.computeIfAbsent((int) (time - at), key -> new ArrayList<>()).add(new SimGame.Change(pos, to));
			}
		}
		if (world == null) throw new IllegalStateException("La grabación del servidor no tiene la región inicial");
		return world;
	}

	private static SimWorld region(JsonObject line) {
		int[] min = Recorded.block(line.get("min")), max = Recorded.block(line.get("max"));
		SimWorld world = new SimWorld(min[0], min[1], min[2], max[0], max[1], max[2]);
		JsonArray palette = line.getAsJsonArray("pal");
		int width = max[0] - min[0] + 1, depth = max[2] - min[2] + 1, at = 0;
		for (JsonElement run : line.getAsJsonArray("rle")) {
			BlockState state = SimWorld.parse(palette.get(run.getAsJsonArray().get(0).getAsInt()).getAsString());
			for (int i = run.getAsJsonArray().get(1).getAsInt(); i > 0; i--, at++) {
				world.set(new BlockPos(min[0] + at % width, min[1] + at / (width * depth), min[2] + at / width % depth), state);
			}
		}
		return world;
	}

	/** Devuelve los ticks de `Travel`, o el motivo de no llegar. */
	private Object simulate(Trip trip) {
		var later = new TreeMap<Integer, List<SimGame.Change>>();
		SimWorld server = world(trip.time, later);
		SimWorld client = world(trip.time, new TreeMap<>());
		SimGame game = new SimGame(client, server, roundTrip, pos -> List.of(), 1);
		JsonObject now = trip.state;
		double[] pos = Recorded.vector(now.get("pos")), vel = Recorded.vector(now.get("vel"));
		game.place(pos[0], pos[1], pos[2], vel[0], vel[1], vel[2], now.get("suelo").getAsBoolean(), now.get("yaw").getAsFloat(),
			now.get("comida").getAsInt(), 0, now.get("mano").getAsInt());
		Travel travel = new Travel(trip.to[0], trip.to[1], trip.to[2]);
		try {
			for (int i = 0; i < LIMIT; i++) {
				game.begin(trip.tick + i);
				for (SimGame.Change change : later.getOrDefault(i, List.of())) game.external(change.pos(), change.state());
				boolean arrived = travel.tick(game, null);
				game.end();
				if (arrived) return i + 1;
			}
		} catch (IllegalStateException error) {
			return error.getMessage();
		}
		return "no terminó";
	}

	private String report() {
		StringBuilder text = new StringBuilder("\n### Viajes entre sectores " + name + " (`mueve-sector`)\n\n"
			+ "| tick | destino | Baritone grabado (ticks) | propio (ticks) |\n|---|---|---|---|\n");
		int theirs = 0, ours = 0, compared = 0;
		for (Trip trip : trips()) {
			Object result = simulate(trip);
			if ("llego".equals(trip.outcome) && result instanceof Integer ticks) {
				theirs += trip.ticks;
				ours += ticks;
				compared++;
			}
			text.append(String.format(Locale.ROOT, "| %d | %.1f %.0f %.1f | %s | %s |%n", trip.tick, trip.to[0], trip.to[1], trip.to[2],
				trip.outcome == null ? "sin resultado" : trip.ticks + " (" + trip.outcome + ")", result));
		}
		return text.append(String.format(Locale.ROOT, "%nLlegan los dos en %d viajes: Baritone %d ticks, propio %d.%n", compared, theirs, ours))
			.toString();
	}
}
