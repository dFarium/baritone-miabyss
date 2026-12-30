package dev.benchclient.sim.batch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import dev.benchclient.sim.ore.SplitMix;

/**
 * La definición de una tanda, leída de JSON (todo opcional salvo `objetivo.metrica` si hay variantes):
 *
 * <pre>
 * {"base": {"a": 1},                                  configuración de referencia
 *  "variantes": [{"a": 2}],                           variantes sueltas, sobre la base
 *  "parametros": {"a": {"valores": [2, 3]}, "b": {"desde": 0, "hasta": 1, "paso": 0.5}},
 *  "modo": "rejilla" | "azar", "muestras": 50, "semillaBarrido": 1,
 *  "objetivo": {"metrica": "ticks", "sentido": "min" | "max",
 *               "restricciones": [{"metrica": "perdidos", "max": 5}]},
 *  "semillas": {"inicial": 32, "maximo": 512, "factor": 2, "mejores": 3, "confirmar": 200},
 *  "limites": {"segundos": 3600, "megas": 1024}, "hilos": 8, "peores": 3, "muestraTraza": 3}
 * </pre>
 *
 * En "azar", `desde`/`hasta` sin `paso` es un intervalo continuo.
 */
public record Sweep(List<Map<String, Object>> variants, String metric, boolean maximize, List<Limit> limits,
	int initialSeeds, int maxSeeds, int factor, int best, int confirmSeeds, double seconds, long bytes, int threads,
	int worst, int sample, long sweepSeed) {

	/** Restricción sobre la media de una métrica. */
	public record Limit(String metric, double min, double max) {}

	/** La variante 0 es siempre la base: la referencia. */
	public static Sweep parse(JsonObject json) {
		Map<String, Object> base = values(object(json, "base"));
		LinkedHashSet<Map<String, Object>> variants = new LinkedHashSet<>();
		variants.add(base);
		if (json.has("variantes")) for (JsonElement v : json.getAsJsonArray("variantes")) variants.add(over(base, values(v.getAsJsonObject())));
		long sweepSeed = (long) number(json, "semillaBarrido", 1);
		JsonObject parameters = object(json, "parametros");
		if (parameters.size() > 0) {
			boolean random = json.has("modo") && json.get("modo").getAsString().equals("azar");
			if (random) {
				SplitMix rng = new SplitMix(sweepSeed);
				for (int i = 0, n = (int) number(json, "muestras", 50); i < n; i++) {
					Map<String, Object> variant = new LinkedHashMap<>(base);
					for (String name : parameters.keySet()) {
						JsonObject p = parameters.getAsJsonObject(name);
						if (!p.has("valores") && !p.has("paso")) {
							variant.put(name, number(p, "desde", 0) + rng.nextDouble() * (number(p, "hasta", 0) - number(p, "desde", 0)));
						} else {
							List<Object> list = list(p);
							variant.put(name, list.get(rng.nextInt(list.size())));
						}
					}
					variants.add(variant);
				}
			} else {
				List<Map<String, Object>> grid = List.of(base);
				for (String name : parameters.keySet()) {
					List<Map<String, Object>> next = new ArrayList<>();
					for (Map<String, Object> partial : grid)
						for (Object value : list(parameters.getAsJsonObject(name))) next.add(over(partial, Map.of(name, value)));
					if (next.size() > 100_000) throw new IllegalArgumentException("la rejilla pasa de 100.000 variantes");
					grid = next;
				}
				variants.addAll(grid);
			}
		}
		JsonObject goal = object(json, "objetivo");
		List<Limit> limits = new ArrayList<>();
		if (goal.has("restricciones")) for (JsonElement e : goal.getAsJsonArray("restricciones")) {
			JsonObject r = e.getAsJsonObject();
			limits.add(new Limit(r.get("metrica").getAsString(), number(r, "min", Double.NEGATIVE_INFINITY),
				number(r, "max", Double.POSITIVE_INFINITY)));
		}
		JsonObject seeds = object(json, "semillas");
		JsonObject caps = object(json, "limites");
		int initial = (int) number(seeds, "inicial", 32);
		return new Sweep(List.copyOf(variants), goal.has("metrica") ? goal.get("metrica").getAsString() : "ticks",
			goal.has("sentido") && goal.get("sentido").getAsString().equals("max"), limits,
			initial, Math.max(initial, (int) number(seeds, "maximo", 512)), Math.max(2, (int) number(seeds, "factor", 2)),
			(int) number(seeds, "mejores", 3), (int) number(seeds, "confirmar", 200), number(caps, "segundos", 3600),
			(long) (number(caps, "megas", 1024) * 1024 * 1024),
			(int) number(json, "hilos", Math.max(1, Runtime.getRuntime().availableProcessors() - 2)),
			(int) number(json, "peores", 3), (int) number(json, "muestraTraza", 3), sweepSeed);
	}

	private static JsonObject object(JsonObject json, String name) {
		return json.has(name) ? json.getAsJsonObject(name) : new JsonObject();
	}

	private static double number(JsonObject json, String name, double fallback) {
		return json.has(name) ? json.get(name).getAsDouble() : fallback;
	}

	static Map<String, Object> values(JsonObject json) {
		Map<String, Object> out = new LinkedHashMap<>();
		json.entrySet().forEach(e -> out.put(e.getKey(), value(e.getValue())));
		return out;
	}

	private static Object value(JsonElement element) {
		JsonPrimitive p = element.getAsJsonPrimitive();
		return p.isBoolean() ? (Object) p.getAsBoolean() : p.isNumber() ? (Object) p.getAsDouble() : p.getAsString();
	}

	private static List<Object> list(JsonObject parameter) {
		List<Object> out = new ArrayList<>();
		if (parameter.has("valores")) parameter.getAsJsonArray("valores").forEach(e -> out.add(value(e)));
		else {
			double from = number(parameter, "desde", 0), to = number(parameter, "hasta", 0), step = number(parameter, "paso", 1);
			if (step <= 0) throw new IllegalArgumentException("paso debe ser positivo");
			// Con índice entero para no acumular el error de sumar el paso.
			for (int i = 0; from + i * step <= to + step * 1e-9; i++) out.add(Math.rint((from + i * step) * 1e9) / 1e9);
		}
		return out;
	}

	private static Map<String, Object> over(Map<String, Object> base, Map<String, Object> changes) {
		Map<String, Object> out = new LinkedHashMap<>(base);
		out.putAll(changes);
		return out;
	}
}
