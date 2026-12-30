package dev.benchclient.sim.tool;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.sim.BlockWorld;
import dev.benchclient.sim.Keys;
import dev.benchclient.sim.Player;
import dev.benchclient.sim.SprintEcho;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Movimiento: estado grabado al acabar el tick anterior + teclas y giro del tick → posición del tick. */
final class Movement {
	/** El estado al acabar un tick. */
	record State(double[] pos, double[] vel, float yaw, Keys keys, boolean sprint, boolean ground, boolean collided, int food) {}

	/** Más de esto en un tick no es andar. */
	private static final double TELEPORT = 1;

	final BlockWorld world;
	/** Ida y vuelta en ticks: la mediana de lo que tardan las confirmaciones de rotura. */
	final int roundTrip;
	/** Por tick: el estado, lo que cambia el mundo y por qué no vale. */
	final List<State> states = new ArrayList<>();
	private final List<List<JsonObject>> changes = new ArrayList<>();
	private final List<String> excluded = new ArrayList<>();
	private final List<Boolean> baritone = new ArrayList<>();
	private final List<JsonObject> lines;

	Movement(List<JsonObject> lines) {
		this.lines = lines;
		world = Recorded.emptyWorld(lines);
		roundTrip = roundTrip(lines);
		JsonObject now = new JsonObject();
		List<JsonObject> pending = new ArrayList<>();
		boolean screen = false, travelling = false;
		for (JsonObject line : lines) {
			switch (line.get("k").getAsString()) {
				case "region", "b" -> pending.add(line);
				case "cont" -> {
					String event = line.get("ev").getAsString();
					if (event.equals("abre")) screen = true;
					else if (event.equals("cierra")) screen = false;
				}
				case "nav" -> {
					String event = line.get("ev").getAsString();
					if (event.equals("destino")) travelling = true;
					else if (event.equals("resultado") || event.equals("cancelado")) travelling = false;
				}
				case "t" -> {
					int tick = line.get("t").getAsInt();
					for (Map.Entry<String, JsonElement> field : line.entrySet()) {
						if (field.getValue().isJsonNull()) now.remove(field.getKey());
						else now.add(field.getKey(), field.getValue());
					}
					String reason = tick == states.size() ? null : "falta el tick anterior";
					while (states.size() < tick) add(null, List.of(), "tick sin grabar", false);
					State state = new State(Recorded.vector(now.get("pos")), Recorded.vector(now.get("vel")), now.get("yaw").getAsFloat(),
						Recorded.keys(now.get("teclas")), now.get("sprint").getAsBoolean(), now.get("suelo").getAsBoolean(),
						now.get("choque").getAsBoolean(), now.get("comida").getAsInt());
					State before = states.isEmpty() ? null : states.get(states.size() - 1);
					if (before == null) reason = "primer tick";
					else if (screen) reason = "interfaz abierta";
					else if (now.has("fluido") && !now.get("fluido").getAsString().equals("no")) reason = "fluido";
					else if (distance(before.pos(), state.pos()) > TELEPORT) reason = "teletransporte";
					add(state, pending, reason, travelling);
					pending = new ArrayList<>();
				}
				default -> {}
			}
		}
	}

	private static int roundTrip(List<JsonObject> lines) {
		Map<Integer, Integer> sent = new HashMap<>();
		List<Integer> trips = new ArrayList<>();
		for (JsonObject line : lines) {
			String kind = line.get("k").getAsString();
			if (!line.has("seq") || !(kind.equals("a") || kind.equals("ack"))) continue;
			int seq = line.get("seq").getAsInt(), tick = line.get("t").getAsInt();
			if (kind.equals("a")) sent.put(seq, tick);
			else if (sent.containsKey(seq)) trips.add(tick - sent.get(seq));
		}
		Collections.sort(trips);
		return trips.isEmpty() ? 0 : trips.get(trips.size() / 2);
	}

	private void add(State state, List<JsonObject> world, String reason, boolean travelling) {
		states.add(state);
		changes.add(world);
		excluded.add(reason);
		baritone.add(travelling);
	}

	static double distance(double[] a, double[] b) {
		return Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]));
	}

	private void apply(int tick) {
		for (JsonObject change : changes.get(tick)) {
			if (change.get("k").getAsString().equals("region")) Recorded.region(world, change);
			else {
				int[] at = Recorded.block(change.get("p"));
				world.set(at[0], at[1], at[2], change.get("a").getAsString());
			}
		}
	}

	private void start(Player player, int tick) {
		State before = states.get(tick);
		player.reset(before.pos()[0], before.pos()[1], before.pos()[2], before.vel()[0], before.vel()[1], before.vel()[2],
			before.ground(), before.sprint(), before.collided());
		player.hadForward(before.keys().forward() && !before.keys().back());
	}

	private static double step(Player player, State now) {
		player.food = now.food();
		player.tick(now.keys(), now.yaw());
		return distance(new double[] {player.x, player.y, player.z}, now.pos());
	}

	private static boolean moving(State before, State now) {
		return !now.keys().equals(Keys.NONE) || distance(before.pos(), now.pos()) > 0;
	}

	String report(String worker) {
		Map<String, Integer> out = new TreeMap<>();
		Stats all = new Stats(), moved = new Stats(), travel = new Stats(), blind = new Stats();
		List<String> worst = new ArrayList<>();
		Player player = new Player(world);
		// A un tick vista, el eco sale de lo que de verdad se mandó.
		SprintEcho echo = new SprintEcho(roundTrip);
		for (int tick = 0; tick < states.size(); tick++) {
			apply(tick);
			if (tick > 0 && states.get(tick - 1) != null) echo.send(tick - 1, states.get(tick - 1).sprint());
			if (excluded.get(tick) != null) {
				out.merge(excluded.get(tick), 1, Integer::sum);
				continue;
			}
			State before = states.get(tick - 1), now = states.get(tick);
			start(player, tick - 1);
			echo.receive(tick, player);
			world.takeBlind();
			double error = step(player, now);
			if (world.takeBlind()) {
				blind.add(error);
				continue;
			}
			if (baritone.get(tick)) travel.add(error);
			else {
				all.add(error);
				if (moving(before, now)) moved.add(error);
				if (error > 0.01) {
					worst.add(String.format(java.util.Locale.ROOT, "t=%d error %.3f teclas %s antes %s/%s grabada %s simulada [%.3f, %.3f, %.3f]",
						tick, error, now.keys(), before.ground() ? "suelo" : "aire", before.collided() ? "choca" : "libre",
						java.util.Arrays.toString(now.pos()), player.x, player.y, player.z));
				}
			}
		}
		StringBuilder text = new StringBuilder("\n### Movimiento " + worker + "\n\n| medida | n | media | p95 | máx | sobre la meta |\n|---|---|---|---|---|---|\n");
		text.append(all.row("1 tick, sin Baritone (meta p95 0,01)", 0.01)).append('\n');
		text.append(moved.row("1 tick, sin Baritone, en movimiento", 0.01)).append('\n');
		text.append(travel.row("1 tick, con Baritone al mando", 0.01)).append('\n');
		text.append(blind.row("1 tick, tocando bloques sin grabar", 0.01)).append('\n');
		for (int window : new int[] {20, 100}) {
			Stats free = new Stats(), busy = new Stats(), dirty = new Stats();
			free(window, free, busy, dirty);
			double goal = window == 20 ? 0.1 : 1;
			String meta = window == 20 ? " (meta p95 0,1)" : " (sin meta; se cuentan > 1)";
			text.append(free.row(window + " ticks libres" + meta, goal)).append('\n');
			text.append(busy.row(window + " ticks libres, con alguna tecla", goal)).append('\n');
			text.append(dirty.row(window + " ticks, tocando bloques sin grabar", goal)).append('\n');
		}
		text.append("\nIda y vuelta medida: ").append(roundTrip).append(" ticks.");
		text.append("\nTicks fuera: ").append(out).append(". Estados sin forma: ").append(world.unsupported()).append('\n');
		text.append("\nPrimeros fallos a 1 tick (de ").append(worst.size()).append("):\n");
		worst.stream().limit(Integer.getInteger("fallos", 0)).forEach(line -> text.append("- ").append(line).append('\n'));
		return text.toString();
	}

	/** Tramos seguidos y sin solaparse, desde el estado grabado: se mide la separación al final de cada uno. */
	private void free(int window, Stats all, Stats busy, Stats dirty) {
		Movement copy = new Movement(lines);
		Player player = new Player(copy.world);
		SprintEcho echo = new SprintEcho(roundTrip);
		int run = 0;
		boolean keys = false, unseen = false;
		for (int tick = 0; tick < copy.states.size(); tick++) {
			copy.apply(tick);
			// Fuera de los tramos se manda lo grabado; dentro, lo que salga del motor.
			if (run == 0 && tick > 0 && copy.states.get(tick - 1) != null) echo.send(tick - 1, copy.states.get(tick - 1).sprint());
			if (copy.excluded.get(tick) != null || copy.baritone.get(tick)) {
				run = 0;
				continue;
			}
			if (run == 0) {
				copy.start(player, tick - 1);
				keys = false;
				unseen = false;
			}
			echo.receive(tick, player);
			copy.world.takeBlind();
			double error = step(player, copy.states.get(tick));
			echo.send(tick, player.sprinting);
			unseen |= copy.world.takeBlind();
			keys |= !copy.states.get(tick).keys().equals(Keys.NONE);
			if (++run == window) {
				if (unseen) dirty.add(error);
				else {
					all.add(error);
					if (keys) busy.add(error);
				}
				run = 0;
			}
		}
	}
}
