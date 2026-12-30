package dev.benchclient.sim.tool;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.sim.BlockWorld;
import dev.benchclient.sim.Box;
import dev.benchclient.sim.Item;
import dev.benchclient.sim.Items;
import dev.benchclient.sim.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Objetos, contra lo que vio el servidor: cada uno se suelta con su posición y velocidad de salida y se compara en los
 * mismos ticks en que hay muestra, y en cuándo lo alcanza un jugador.
 */
final class Drops {
	/** Ticks que se sigue mirando tras la recogida real, por si la calculada llega tarde. */
	private static final int LATE = 40;

	private static final class Track {
		Item item;
		int spawned;
		int reached = -1;
		int pickedUp = -1;
		boolean gone;
		/** La última muestra posado y su error. */
		double restError = -1;
	}

	private Drops() {}

	static String report(List<JsonObject> lines, String who) {
		BlockWorld world = Recorded.emptyWorld(lines);
		Items items = new Items(world);
		Map<Integer, Track> tracks = new TreeMap<>();
		List<Track> ghosts = new ArrayList<>();
		Map<String, double[]> players = new HashMap<>();
		Stats samples = new Stats(), rest = new Stats();
		Map<Integer, Integer> pickup = new TreeMap<>();
		Map<String, Integer> fates = new TreeMap<>();
		Map<Integer, List<JsonObject>> byTick = new TreeMap<>();
		int last = 0;
		for (JsonObject line : lines) {
			String kind = line.get("k").getAsString();
			if (kind.equals("region") && line.get("fase").getAsString().equals("inicio")) Recorded.region(world, line);
			if (!List.of("tick", "o+", "o", "o-", "b").contains(kind)) continue;
			int tick = line.get("t").getAsInt();
			last = Math.max(last, tick);
			byTick.computeIfAbsent(tick, key -> new ArrayList<>()).add(line);
		}
		Map<Integer, Integer> simulatedMerges = new HashMap<>();
		// La primera muestra en que cada objeto se separa, para ver por qué.
		Map<Integer, String> diverged = new TreeMap<>();
		for (int tick = 0; tick <= last + LATE; tick++) {
			List<JsonObject> now = byTick.getOrDefault(tick, List.of());
			for (JsonObject line : now) {
				if (line.get("k").getAsString().equals("b")) {
					int[] at = Recorded.block(line.get("p"));
					world.set(at[0], at[1], at[2], line.get("a").getAsString());
				} else if (line.get("k").getAsString().equals("tick") && line.has("j")) {
					for (Map.Entry<String, JsonElement> player : line.getAsJsonObject("j").entrySet()) {
						JsonElement pos = player.getValue().getAsJsonObject().get("pos");
						if (pos != null) players.put(player.getKey(), Recorded.vector(pos));
					}
				}
			}
			items.tick((from, to) -> simulatedMerges.put(from.id, to.id));
			for (Track ghost : ghosts) {
				ghost.item.tick(world);
				reach(ghost, players, who, tick);
			}
			int current = tick;
			ghosts.removeIf(ghost -> ghost.reached >= 0 || current - ghost.pickedUp >= LATE);
			for (Item item : items.all()) reach(tracks.get(item.id), players, who, tick);
			for (JsonObject line : now) {
				String kind = line.get("k").getAsString();
				if (kind.equals("o+")) spawn(line, items, tracks, world, tick, sameTick(now, line));
				Track track = kind.equals("o") || kind.equals("o-") ? tracks.get(line.get("id").getAsInt()) : null;
				if (track == null || track.gone) continue;
				if (kind.equals("o") && line.has("pos")) {
					if (simulatedMerges.containsKey(track.item.id)) continue;
					double error = Movement.distance(new double[] {track.item.x, track.item.y, track.item.z}, Recorded.vector(line.get("pos")));
					samples.add(error);
					if (error > 0.01) {
						double[] seen = Recorded.vector(line.get("pos"));
						diverged.putIfAbsent(track.item.id, String.format(java.util.Locale.ROOT,
							"t=%d (salió %d) id=%d error %.3f grabada %s simulada [%.3f, %.3f, %.3f] casilla grabada %s", tick, track.spawned,
							track.item.id, error, java.util.Arrays.toString(seen), track.item.x, track.item.y, track.item.z,
							world.state((int) Math.floor(seen[0]), (int) Math.floor(seen[1]), (int) Math.floor(seen[2]))));
					}
					track.restError = line.get("suelo").getAsBoolean() ? error : -1;
					if (line.has("n")) track.item.count = line.get("n").getAsInt();
				} else if (kind.equals("o-")) {
					String fate = line.get("fin").getAsString();
					track.gone = true;
					if (track.restError >= 0) rest.add(track.restError);
					if (fate.equals("fusion")) {
						Integer into = simulatedMerges.get(track.item.id);
						fates.merge(into != null && into == line.get("en").getAsInt() ? "fusión igual"
							: into != null ? "fusión con otro"
							: simulatedMerges.containsValue(track.item.id) ? "fusión al revés" : "fusión no reproducida", 1, Integer::sum);
					} else {
						fates.merge(simulatedMerges.containsKey(track.item.id) ? fate + " (fundido antes en el cálculo)" : fate, 1, Integer::sum);
					}
					if (fate.equals("recogido") && line.has("jug") && !simulatedMerges.containsKey(track.item.id)
							&& (who == null || who.equals(line.get("jug").getAsString()))) {
						track.pickedUp = tick;
						if (track.reached < 0) ghosts.add(track);
					}
					items.remove(track.item.id);
				}
			}
		}
		int never = 0, exact = 0, near = 0, total = 0;
		for (Track track : tracks.values()) {
			if (track.pickedUp < 0) continue;
			total++;
			if (track.reached < 0) {
				never++;
				continue;
			}
			int difference = track.reached - track.pickedUp;
			pickup.merge(Math.max(-20, Math.min(20, difference)), 1, Integer::sum);
			if (difference == 0) exact++;
			else if (Math.abs(difference) == 1) near++;
		}
		StringBuilder text = new StringBuilder("\n### Objetos (recogidos por " + (who == null ? "cualquiera" : who)
			+ ")\n\n| medida | n | media | p95 | máx | sobre 0,01 |\n|---|---|---|---|---|---|\n");
		text.append(samples.row("posición en cada muestra del servidor", 0.01)).append('\n');
		text.append(rest.row("posición en la última muestra posado", 0.01)).append('\n');
		text.append("\nTick de recogida: ").append(total).append(" objetos, ").append(exact).append(" exactos, ").append(near)
			.append(" a ±1, ").append(total - exact - near - never).append(" a más, ").append(never).append(" nunca alcanzados. ")
			.append("Calculado − real (recortado a ±20): ").append(pickup).append(".\n");
		text.append("Finales: ").append(fates).append(". Estados sin forma: ").append(world.unsupported()).append(".\n");
		text.append("Objetos que se separan más de 0,01 en alguna muestra: ").append(diverged.size()).append(" de ").append(tracks.size()).append(".\n");
		diverged.values().stream().limit(Integer.getInteger("fallos", 0)).forEach(line -> text.append("- ").append(line).append('\n'));
		return text.toString();
	}

	private static void spawn(JsonObject line, Items items, Map<Integer, Track> tracks, BlockWorld world, int tick, boolean tickNow) {
		double[] pos = Recorded.vector(line.get("pos")), vel = Recorded.vector(line.get("vel"));
		if (line.has("de") && line.get("de").isJsonArray()) {
			// El cambio de bloque llega apuntado un tick después que el objeto que suelta.
			int[] at = Recorded.block(line.get("de"));
			world.set(at[0], at[1], at[2], "minecraft:air");
		}
		Track track = new Track();
		track.spawned = tick;
		track.item = new Item(line.get("id").getAsInt(), line.get("objeto").getAsString(), line.get("n").getAsInt(), 64,
			pos[0], pos[1], pos[2], vel[0], vel[1], vel[2], line.get("retardo").getAsInt());
		tracks.put(track.item.id, track);
		items.add(track.item);
		if (tickNow) track.item.tick(world);
	}

	/**
	 * Lo normal es que la rotura quede apuntada un tick después que lo que suelta. Apuntada en el mismo, se rompió antes de
	 * que ese tick pasara por los objetos, así que ya da su primer paso.
	 */
	private static boolean sameTick(List<JsonObject> now, JsonObject spawn) {
		if (!spawn.has("de")) return false;
		return now.stream().anyMatch(line -> line.get("k").getAsString().equals("b") && line.get("p").equals(spawn.get("de"))
			&& line.get("a").getAsString().equals("minecraft:air"));
	}

	private static void reach(Track track, Map<String, double[]> players, String who, int tick) {
		if (track == null || track.reached >= 0) return;
		for (Map.Entry<String, double[]> player : players.entrySet()) {
			if (who != null && !who.equals(player.getKey())) continue;
			double[] at = player.getValue();
			Box box = new Box(at[0] - Player.HALF_WIDTH, at[1], at[2] - Player.HALF_WIDTH,
				at[0] + Player.HALF_WIDTH, at[1] + Player.HEIGHT, at[2] + Player.HALF_WIDTH);
			if (Items.reaches(box, track.item)) track.reached = tick;
		}
	}
}
