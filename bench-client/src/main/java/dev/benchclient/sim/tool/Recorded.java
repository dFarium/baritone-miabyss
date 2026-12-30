package dev.benchclient.sim.tool;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.benchclient.sim.BlockWorld;
import dev.benchclient.sim.Keys;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/** Lectura de una grabación (docs/20). */
public final class Recorded {
	private Recorded() {}

	public static List<JsonObject> lines(Path file) {
		try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8))) {
			List<JsonObject> lines = new ArrayList<>();
			for (String line = in.readLine(); line != null; line = in.readLine()) {
				if (!line.isBlank()) lines.add(JsonParser.parseString(line).getAsJsonObject());
			}
			return lines;
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
	}

	public static double[] vector(JsonElement element) {
		JsonArray list = element.getAsJsonArray();
		double[] values = new double[list.size()];
		for (int i = 0; i < values.length; i++) values[i] = list.get(i).getAsDouble();
		return values;
	}

	public static Keys keys(JsonElement element) {
		List<String> down = new ArrayList<>();
		if (element != null) element.getAsJsonArray().forEach(key -> down.add(key.getAsString()));
		return new Keys(down.contains("adelante"), down.contains("atras"), down.contains("izquierda"), down.contains("derecha"),
			down.contains("saltar"), down.contains("correr"));
	}

	public static int[] block(JsonElement element) {
		JsonArray list = element.getAsJsonArray();
		return new int[] {list.get(0).getAsInt(), list.get(1).getAsInt(), list.get(2).getAsInt()};
	}

	/** Vuelca una región en el mundo, en orden y, z, x. Lo no cargado no borra lo que ya se sabía. */
	public static void region(BlockWorld world, JsonObject line) {
		int[] min = block(line.get("min")), max = block(line.get("max"));
		JsonArray palette = line.getAsJsonArray("pal");
		int x = min[0], y = min[1], z = min[2];
		for (JsonElement run : line.getAsJsonArray("rle")) {
			JsonArray pair = run.getAsJsonArray();
			String state = palette.get(pair.get(0).getAsInt()).getAsString();
			for (int i = pair.get(1).getAsInt(); i > 0; i--) {
				if (!state.equals("?")) world.set(x, y, z, state);
				if (++x > max[0]) {
					x = min[0];
					if (++z > max[2]) {
						z = min[2];
						y++;
					}
				}
			}
		}
	}

	/** Un mundo que cubre todas las regiones de la grabación, todavía vacío. */
	public static BlockWorld emptyWorld(List<JsonObject> lines) {
		int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
		int[] max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		for (JsonObject line : lines) {
			if (!"region".equals(line.get("k").getAsString())) continue;
			int[] from = block(line.get("min")), to = block(line.get("max"));
			for (int i = 0; i < 3; i++) {
				min[i] = Math.min(min[i], from[i]);
				max[i] = Math.max(max[i], to[i]);
			}
		}
		return new BlockWorld(min[0], min[1], min[2], max[0], max[1], max[2]);
	}
}
