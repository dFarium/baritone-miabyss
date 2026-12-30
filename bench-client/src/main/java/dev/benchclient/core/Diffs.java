package dev.benchclient.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/** Lo que se ahorra al grabar: solo lo que cambia, y las zonas de bloques por tramos iguales. */
public final class Diffs {
	private Diffs() {}

	/** Las líneas periódicas: un campo omitido no cambió; el que desaparece sale como null. */
	public static final class Fields {
		private final Map<String, JsonElement> last = new LinkedHashMap<>();

		/** Añade a `line` los campos de `now` que cambiaron; devuelve true si añadió alguno. */
		public boolean add(JsonObject line, JsonObject now) {
			boolean any = false;
			for (var entry : now.entrySet()) {
				JsonElement before = last.put(entry.getKey(), entry.getValue());
				if (entry.getValue().equals(before)) continue;
				line.add(entry.getKey(), entry.getValue());
				any = true;
			}
			for (var iterator = last.keySet().iterator(); iterator.hasNext();) {
				String name = iterator.next();
				if (now.has(name)) continue;
				iterator.remove();
				line.add(name, JsonNull.INSTANCE);
				any = true;
			}
			return any;
		}
	}

	/**
	 * Una caja de bloques con ambos extremos incluidos, en orden y, z, x. `state` da el nombre completo de la casilla
	 * número `index` en ese orden.
	 */
	public static JsonObject region(int[] min, int[] max, IntFunction<String> state) {
		int size = (max[0] - min[0] + 1) * (max[1] - min[1] + 1) * (max[2] - min[2] + 1);
		List<String> palette = new ArrayList<>();
		Map<String, Integer> index = new LinkedHashMap<>();
		JsonArray runs = new JsonArray();
		int current = -1;
		int count = 0;
		for (int i = 0; i < size; i++) {
			String name = state.apply(i);
			Integer at = index.get(name);
			if (at == null) {
				at = palette.size();
				index.put(name, at);
				palette.add(name);
			}
			if (at != current) {
				if (count > 0) runs.add(array(current, count));
				current = at;
				count = 0;
			}
			count++;
		}
		if (count > 0) runs.add(array(current, count));
		JsonObject region = new JsonObject();
		region.add("min", array(min[0], min[1], min[2]));
		region.add("max", array(max[0], max[1], max[2]));
		JsonArray pal = new JsonArray();
		palette.forEach(pal::add);
		region.add("pal", pal);
		region.add("rle", runs);
		return region;
	}

	/**
	 * Las constantes simples de esas clases, con las privadas: así ninguna que use una decisión se queda sin grabar al
	 * añadirla.
	 */
	public static JsonObject constants(Class<?>... classes) {
		JsonObject all = new JsonObject();
		for (Class<?> owner : classes) {
			for (var field : owner.getDeclaredFields()) {
				int modifiers = field.getModifiers();
				if (!Modifier.isStatic(modifiers) || !Modifier.isFinal(modifiers)) continue;
				Object value;
				try {
					field.setAccessible(true);
					value = field.get(null);
				} catch (ReflectiveOperationException | RuntimeException error) {
					continue;
				}
				String name = owner.getSimpleName() + "." + field.getName();
				if (value instanceof Number number) all.addProperty(name, number);
				else if (value instanceof Boolean flag) all.addProperty(name, flag);
				else if (value instanceof String text) all.addProperty(name, text);
				else if (value instanceof double[] list) all.add(name, numbers(java.util.Arrays.stream(list).boxed().toList()));
				else if (value instanceof java.util.Set<?> set) all.add(name, new JsonPrimitive(set.toString()));
			}
		}
		return all;
	}

	private static JsonArray numbers(List<? extends Number> values) {
		JsonArray array = new JsonArray();
		values.forEach(array::add);
		return array;
	}

	/** Quita cualquier campo «token», esté donde esté. Devuelve una copia. */
	public static JsonElement withoutSecrets(JsonElement value) {
		if (value.isJsonObject()) {
			JsonObject clean = new JsonObject();
			value.getAsJsonObject().entrySet().forEach(entry -> {
				if (!entry.getKey().toLowerCase(java.util.Locale.ROOT).contains("token")) {
					clean.add(entry.getKey(), withoutSecrets(entry.getValue()));
				}
			});
			return clean;
		}
		if (value.isJsonArray()) {
			JsonArray clean = new JsonArray();
			value.getAsJsonArray().forEach(item -> clean.add(withoutSecrets(item)));
			return clean;
		}
		return value;
	}

	public static JsonArray array(int... values) {
		JsonArray array = new JsonArray();
		for (int value : values) array.add(value);
		return array;
	}

	/** Posiciones de entidades y del jugador: tres decimales. */
	public static double round(double value) {
		return Math.round(value * 1000) / 1000.0;
	}

	public static JsonArray point(double x, double y, double z) {
		JsonArray array = new JsonArray();
		array.add(round(x));
		array.add(round(y));
		array.add(round(z));
		return array;
	}
}
