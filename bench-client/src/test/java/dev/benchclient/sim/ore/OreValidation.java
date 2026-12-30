package dev.benchclient.sim.ore;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Repite las roturas de una `grabacion-servidor.jsonl.gz` con muchas semillas y compara lo que habrían puesto las
 * vetas con lo que puso Orey. Uso: `OreValidation <grabacion> [semillas]`.
 */
public final class OreValidation {
	private static final String STONE = "minecraft:stone";

	public static void main(String[] args) throws IOException {
		int seeds = args.length > 1 ? Integer.parseInt(args[1]) : 2000;
		Map<VeinField.Cell, String> initial = new HashMap<>();
		List<JsonObject> changes = new ArrayList<>();
		try (BufferedReader in = new BufferedReader(new InputStreamReader(
			new GZIPInputStream(Files.newInputStream(Path.of(args[0]))), StandardCharsets.UTF_8))) {
			for (String line; (line = in.readLine()) != null;) {
				JsonObject o = JsonParser.parseString(line).getAsJsonObject();
				String kind = o.get("k").getAsString();
				if (kind.equals("region") && o.get("t").getAsInt() == 0) read(o, initial);
				if (kind.equals("b")) changes.add(o);
			}
		}
		Map<String, Integer> recorded = new HashMap<>();
		int stoneBreaks = 0;
		if (args.length > 2) recorded.put("minecraft:gravel", Integer.parseInt(args[2]));
		for (JsonObject c : changes) {
			String from = c.get("de").getAsString(), to = c.get("a").getAsString();
			if (from.equals(STONE) && (to.contains("_ore") || to.startsWith("minecraft:gravel"))) recorded.merge(to, 1, Integer::sum);
			if (c.get("por").getAsString().equals("rotura") && from.equals(STONE)) stoneBreaks++;
		}
		System.out.println("roturas de piedra grabadas: " + stoneBreaks + "; semillas: " + seeds);
		for (VeinField.Growth growth : VeinField.Growth.values()) {
			Map<String, int[]> blocks = new HashMap<>(), veins = new HashMap<>();
			long rolled = 0, placed = 0, truncated = 0, total = 0;
			for (int s = 0; s < seeds; s++) {
				VeinField field = new VeinField(s, growth, VeinField.LAYER_ONE);
				Map<VeinField.Cell, String> world = new HashMap<>(initial);
				List<VeinField.Vein> pending = new ArrayList<>();
				int tick = -1;
				for (JsonObject c : changes) {
					String why = c.get("por").getAsString();
					if (why.equals("barrido")) continue;
					if (c.get("t").getAsInt() != tick) {
						for (VeinField.Vein vein : pending) vein.cells().forEach(cell -> world.put(cell, vein.block()));
						pending.clear();
						tick = c.get("t").getAsInt();
					}
					JsonArray p = c.getAsJsonArray("p");
					int x = p.get(0).getAsInt(), y = p.get(1).getAsInt(), z = p.get(2).getAsInt();
					// Lo puesto por un jugador no es piedra natural: se marca con otro nombre.
					String to = c.get("a").getAsString();
					world.put(new VeinField.Cell(x, y, z), to.equals(STONE) ? "puesta" : to);
					if (!why.equals("rotura") || !c.get("de").getAsString().equals(STONE)) continue;
					VeinField.Vein vein = field.onBreak(x, y, z, (a, b, d) -> STONE.equals(world.get(new VeinField.Cell(a, b, d))));
					if (vein == null) continue;
					pending.add(vein);
					total++;
					if (!vein.place()) {
						blocks.computeIfAbsent(vein.block(), k -> new int[seeds])[s] += vein.items();
						veins.computeIfAbsent(vein.block(), k -> new int[seeds])[s]++;
						continue;
					}
					rolled += vein.rolled();
					placed += vein.cells().size();
					if (vein.lost() > 0) truncated++;
					blocks.computeIfAbsent(vein.block(), k -> new int[seeds])[s] += vein.cells().size();
					if (!vein.cells().isEmpty()) veins.computeIfAbsent(vein.block(), k -> new int[seeds])[s]++;
				}
			}
			System.out.printf("%s: recortadas %.2f %% de las vetas, se coloca %.2f %% de lo sorteado%n", growth,
				100.0 * truncated / total, 100.0 * placed / rolled);
			print("bloques", blocks, recorded);
			print("vetas", veins, Map.of());
		}
	}

	private static void print(String what, Map<String, int[]> simulated, Map<String, Integer> recorded) {
		simulated.keySet().stream().sorted().forEach(block -> {
			int[] v = simulated.get(block);
			Arrays.sort(v);
			double mean = Arrays.stream(v).average().orElse(0);
			Integer real = recorded.get(block);
			System.out.printf("  %s %s: media %.1f, p2,5 %d, p97,5 %d", what, block, mean, v[v.length / 40], v[v.length - 1 - v.length / 40]);
			if (real != null) System.out.printf(", grabado %d (percentil %.0f)", real,
				100.0 * Arrays.stream(v).filter(n -> n < real).count() / v.length);
			System.out.println();
		});
	}

	private static void read(JsonObject region, Map<VeinField.Cell, String> world) {
		JsonArray min = region.getAsJsonArray("min"), max = region.getAsJsonArray("max"), palette = region.getAsJsonArray("pal");
		int x0 = min.get(0).getAsInt(), y0 = min.get(1).getAsInt(), z0 = min.get(2).getAsInt();
		int sx = max.get(0).getAsInt() - x0 + 1, sz = max.get(2).getAsInt() - z0 + 1;
		int index = 0;
		for (JsonElement run : region.getAsJsonArray("rle")) {
			String block = palette.get(run.getAsJsonArray().get(0).getAsInt()).getAsString();
			for (int n = run.getAsJsonArray().get(1).getAsInt(); n > 0; n--, index++)
				world.putIfAbsent(new VeinField.Cell(x0 + index % sx, y0 + index / (sx * sz), z0 + index / sx % sz), block);
		}
	}
}
