package dev.benchclient.sim.tool;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.sim.Mining;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Minado: cuántos ticks tardó cada rotura (del empezar al terminar, ambos incluidos) y cuántos salen calculados. */
final class Breaks {
	private record Tick(boolean ground, int slot, int haste) {}

	private static final class Attempt {
		int[] at;
		int start;
		int end = -1;
		String block;
		JsonObject tool;
		boolean baritone;
		boolean aborted;
	}

	private Breaks() {}

	static String report(String worker, List<JsonObject> lines) {
		Map<Integer, Tick> ticks = new HashMap<>();
		Map<Integer, JsonObject> inventory = new HashMap<>();
		List<Attempt> attempts = new ArrayList<>();
		Map<String, String> vanished = new HashMap<>();
		Attempt open = null;
		JsonObject now = new JsonObject();
		boolean travelling = false;
		for (JsonObject line : lines) {
			String kind = line.get("k").getAsString();
			int tick = line.get("t").getAsInt();
			switch (kind) {
				case "t" -> {
					for (Map.Entry<String, JsonElement> field : line.entrySet()) {
						if (field.getValue().isJsonNull()) now.remove(field.getKey());
						else now.add(field.getKey(), field.getValue());
					}
					int haste = 0;
					if (now.has("efectos")) {
						for (JsonElement effect : now.getAsJsonArray("efectos")) {
							JsonObject each = effect.getAsJsonObject();
							if (each.get("id").getAsString().equals("minecraft:haste")) haste = each.get("nivel").getAsInt();
						}
					}
					ticks.put(tick, new Tick(now.get("suelo").getAsBoolean(), now.get("mano").getAsInt(), haste));
				}
				case "inv" -> inventory.put(line.get("casilla").getAsInt(), line);
				case "nav" -> {
					String event = line.get("ev").getAsString();
					if (event.equals("destino")) travelling = true;
					else if (event.equals("resultado") || event.equals("cancelado")) travelling = false;
				}
				case "b" -> {
					String at = line.get("p").toString();
					if (line.get("a").getAsString().equals("minecraft:air")) vanished.put(at + "@" + tick, line.get("de").getAsString());
				}
				case "a" -> {
					String action = line.get("accion").getAsString();
					if (action.equals("start_destroy_block")) {
						open = new Attempt();
						open.at = Recorded.block(line.get("p"));
						open.start = tick;
						open.baritone = travelling;
						// La mano se cambia antes de empezar: vale la última casilla anunciada.
						open.tool = inventory.get(selected(lines, ticks, tick));
						attempts.add(open);
					} else if (open != null && action.equals("stop_destroy_block")) {
						open.end = tick;
						open = null;
					} else if (open != null && action.equals("abort_destroy_block")) {
						open.aborted = true;
						open = null;
					} else if (action.equals("casilla")) {
						now.addProperty("elegida", line.get("casilla").getAsInt());
					}
				}
				default -> {}
			}
		}
		return table(worker, attempts, ticks, vanished);
	}

	/** La casilla en la mano durante el tick: la del final de ese mismo tick. */
	private static int selected(List<JsonObject> lines, Map<Integer, Tick> ticks, int tick) {
		Tick before = ticks.get(tick - 1);
		return before == null ? 0 : before.slot();
	}

	private static String table(String worker, List<Attempt> attempts, Map<Integer, Tick> ticks, Map<String, String> vanished) {
		Map<String, TreeMap<Integer, Integer>> differences = new TreeMap<>();
		Map<String, Integer> other = new TreeMap<>();
		Map<Integer, Integer> perTick = new HashMap<>();
		List<String> failures = new ArrayList<>();
		for (Attempt attempt : attempts) {
			String p = "[" + attempt.at[0] + "," + attempt.at[1] + "," + attempt.at[2] + "]";
			if (attempt.aborted) {
				other.merge("abandonadas a medias", 1, Integer::sum);
				continue;
			}
			// Sin «terminar»: cayó en el acto si el bloque desapareció en ese mismo tick.
			int end = attempt.end >= 0 ? attempt.end : vanished.containsKey(p + "@" + attempt.start) ? attempt.start : -1;
			if (end < 0) {
				other.merge("sin final conocido", 1, Integer::sum);
				continue;
			}
			String block = vanished.get(p + "@" + end);
			if (block == null) {
				other.merge("sin el cambio de bloque grabado", 1, Integer::sum);
				continue;
			}
			float hardness = Mining.hardness(block);
			if (hardness < 0) {
				other.merge("dureza desconocida: " + block, 1, Integer::sum);
				continue;
			}
			// Cada tick con el suelo y la mano que había: el controlador actúa antes de moverse.
			Mining mining = new Mining();
			int calculated = -1;
			for (int tick = attempt.start; tick < attempt.start + 400; tick++) {
				Tick before = ticks.get(Math.min(tick - 1, end));
				Tick effects = ticks.getOrDefault(tick, before);
				if (before == null) break;
				float speed = speed(block, hardness, attempt.tool, effects.haste(), before.ground());
				boolean broke = tick == attempt.start && mining.start(tick, speed);
				if (broke || mining.advance(tick, speed)) {
					calculated = tick - attempt.start + 1;
					break;
				}
			}
			int actual = end - attempt.start + 1;
			perTick.merge(end, 1, Integer::sum);
			String group = block.replaceAll("\\[.*", "").replace("minecraft:", "") + (attempt.baritone ? " (Baritone)" : "");
			differences.computeIfAbsent(group, key -> new TreeMap<>()).merge(actual - calculated, 1, Integer::sum);
			if (Math.abs(actual - calculated) > 1) {
				failures.add("t=" + attempt.start + " " + group + " real " + actual + " calculado " + calculated);
			}
		}
		StringBuilder text = new StringBuilder("\n### Minado " + worker
			+ "\n\n| bloque | roturas | exactas | ±1 | fuera | real − calculado: cuántas |\n|---|---|---|---|---|---|\n");
		int total = 0, exact = 0, near = 0;
		for (var entry : differences.entrySet()) {
			int count = entry.getValue().values().stream().mapToInt(Integer::intValue).sum();
			int zero = entry.getValue().getOrDefault(0, 0);
			int one = entry.getValue().getOrDefault(1, 0) + entry.getValue().getOrDefault(-1, 0);
			total += count;
			exact += zero;
			near += one;
			text.append("| ").append(entry.getKey()).append(" | ").append(count).append(" | ").append(zero).append(" | ").append(one)
				.append(" | ").append(count - zero - one).append(" | ").append(entry.getValue()).append(" |\n");
		}
		text.append("| total (meta 95 % exactas o ±1) | ").append(total).append(" | ").append(exact).append(" | ").append(near)
			.append(" | ").append(total - exact - near).append(" | ")
			.append(String.format(java.util.Locale.ROOT, "%.2f %% exactas o ±1", total == 0 ? 0 : 100.0 * (exact + near) / total)).append(" |\n");
		text.append("\nNo comparadas: ").append(other).append(". Ticks con más de una rotura: ")
			.append(perTick.values().stream().filter(n -> n > 1).count()).append(".\n");
		failures.stream().limit(Integer.getInteger("fallos", 0)).forEach(line -> text.append("- ").append(line).append('\n'));
		return text.toString();
	}

	private static float speed(String block, float hardness, JsonObject item, int haste, boolean ground) {
		String name = item == null || !item.has("objeto") || item.get("objeto").isJsonNull() ? "" : item.get("objeto").getAsString();
		boolean pickaxe = name.endsWith("_pickaxe");
		boolean rock = block.startsWith("minecraft:stone") || block.startsWith("minecraft:cobblestone") || block.contains("_ore");
		float tool = pickaxe && rock ? name.equals("minecraft:netherite_pickaxe") ? 9 : name.equals("minecraft:diamond_pickaxe") ? 8 : 6 : 1;
		int efficiency = 0;
		if (item != null && item.has("encantamientos") && item.getAsJsonObject("encantamientos").has("minecraft:efficiency")) {
			efficiency = item.getAsJsonObject("encantamientos").get("minecraft:efficiency").getAsInt();
		}
		return Mining.speed(hardness, tool, efficiency, haste, pickaxe || !rock, ground);
	}
}
