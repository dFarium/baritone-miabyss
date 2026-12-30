package dev.benchclient.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Las decisiones de la grabación (docs/20): el único sitio que escribe `d` y `df`. Solo anota: nada del worker lo
 * consulta. Apagado, `on()` es falso y quien decide no reúne candidatos. Solo desde el hilo del tick.
 */
public final class Decisions {
	/** Con qué acaba una decisión. */
	public enum End {
		HECHO, LLEGO, CAMBIO, ABANDONO, IMPOSIBLE, INTERRUMPIDO;

		private final String text = name().toLowerCase(java.util.Locale.ROOT);
	}

	private record Open(int id, String signature, String ref) {}

	private static Consumer<JsonObject> sink;
	private static int tick;
	private static int next;
	/** Lo gastado reuniendo candidatos desde la última consulta, en nanosegundos. */
	private static long spent;
	/** La decisión vigente de cada hueco, y la última que hubo. */
	private static final Map<String, Open> open = new HashMap<>();
	private static final Map<String, Integer> previous = new HashMap<>();

	private Decisions() {}

	public static void enable(Consumer<JsonObject> lines) {
		sink = lines;
		tick = 0;
		next = 1;
		open.clear();
		previous.clear();
	}

	/** Cierra como interrumpidas las que queden, para que ninguna se quede sin desenlace. */
	public static void disable() {
		if (sink == null) return;
		List.copyOf(open.keySet()).forEach(slot -> end(slot, End.INTERRUMPIDO, "fin de la grabación"));
		sink = null;
	}

	public static long takeSpent() {
		long taken = spent;
		spent = 0;
		return taken;
	}

	public static boolean on() {
		return sink != null;
	}

	public static void tick(int value) {
		tick = value;
	}

	/** `of`: el tipo de la tabla de docs/20; `h`: heurística y versión. */
	public static Builder of(String of, String h) {
		return new Builder(of, h);
	}

	/** Desenlace de la decisión vigente del hueco (el tipo, o el tipo y `slot`); sin ninguna no hace nada. */
	public static void end(String slot, End end, String reason) {
		if (sink == null) return;
		Open was = open.remove(slot);
		if (was == null) return;
		JsonObject line = new JsonObject();
		line.addProperty("k", "df");
		line.addProperty("t", tick);
		line.addProperty("id", was.id);
		line.addProperty("fin", end.text);
		if (reason != null) line.addProperty("motivo", reason);
		sink.accept(line);
	}

	/** Cierra las vigentes que apuntaban a eso: un bloque que ya cambió, un objeto que ya no está. */
	public static void gone(String ref, End end, String reason) {
		if (sink == null) return;
		open.entrySet().stream().filter(entry -> ref.equals(entry.getValue().ref)).map(Map.Entry::getKey).toList()
			.forEach(slot -> end(slot, end, reason));
	}

	/** Un candidato: sus datos, y el puntaje o el descarte. */
	public static final class Candidate {
		private final JsonObject data = new JsonObject();
		/** Lo que lo identifica entre ticks: las distancias, que cambian solas, no entran. */
		private final StringBuilder identity = new StringBuilder();

		/** Un dato que identifica al candidato. */
		public Candidate id(String name, Object value) {
			data.add(name, json(value));
			identity.append(name).append('=').append(data.get(name)).append(';');
			return this;
		}

		/** Un dato que acompaña y puede cambiar sin que la decisión sea otra. */
		public Candidate with(String name, Object value) {
			data.add(name, json(value));
			return this;
		}

		/** Los valores que usa el comparador, en su orden de desempate: gana el menor. */
		public Candidate score(double... values) {
			JsonArray s = new JsonArray();
			// Sin redondear: dos distancias casi iguales cambiarían de orden.
			for (double value : values) s.add(value);
			data.add("s", s);
			return this;
		}

		/** Descartado. */
		public Candidate discard(String reason) {
			data.addProperty("x", reason);
			identity.append("x=").append(reason);
			return this;
		}
	}

	public static final class Builder {
		private final String of;
		private final String h;
		private String slot;
		private double[] from;
		private final JsonObject en = new JsonObject();
		private final List<Candidate> candidates = new ArrayList<>();
		private Candidate chosen;
		private String none;
		private String ref;
		private final long opened = System.nanoTime();

		private Builder(String of, String h) {
			this.of = of;
			this.h = h;
			slot = of;
		}

		/** Cuando un mismo tipo se decide en sitios independientes, cada uno lleva el suyo. */
		public Builder slot(String name) {
			slot = of + "/" + name;
			return this;
		}

		public Builder from(double x, double y, double z) {
			from = new double[] {x, y, z};
			return this;
		}

		public Builder en(String name, Object value) {
			en.add(name, json(value));
			return this;
		}

		public Candidate candidate() {
			Candidate candidate = new Candidate();
			candidates.add(candidate);
			return candidate;
		}

		public Builder chose(Candidate candidate) {
			chosen = candidate;
			return this;
		}

		/** A qué apunta lo elegido, para cerrarla con `gone`. */
		public Builder ref(String value) {
			ref = value;
			return this;
		}

		/** No se eligió ninguno. */
		public Builder none(String reason) {
			none = reason;
			return this;
		}

		/** Se escribe solo si cambian el elegido, los candidatos o los descartes. */
		public void commit() {
			if (sink == null) return;
			write();
			spent += System.nanoTime() - opened;
		}

		private void write() {
			List<String> ids = new ArrayList<>(candidates.size());
			for (Candidate candidate : candidates) ids.add(candidate.identity.toString());
			Collections.sort(ids);
			String signature = (chosen == null ? "ninguno:" + none : chosen.identity.toString()) + "|" + String.join(",", ids);
			Open was = open.get(slot);
			if (was != null && was.signature.equals(signature)) return;
			if (was != null) end(slot, End.CAMBIO, null);
			int id = next++;
			JsonObject line = new JsonObject();
			line.addProperty("k", "d");
			line.addProperty("t", tick);
			line.addProperty("id", id);
			line.addProperty("of", of);
			line.addProperty("h", h);
			if (from != null) line.add("desde", Diffs.point(from[0], from[1], from[2]));
			line.add("en", en);
			JsonArray all = new JsonArray();
			candidates.forEach(candidate -> all.add(candidate.data));
			line.add("cand", all);
			if (chosen == null) {
				line.add("a", JsonNull.INSTANCE);
				line.addProperty("motivo", none);
			} else {
				line.addProperty("a", candidates.indexOf(chosen));
			}
			Integer before = previous.put(slot, id);
			if (before != null) line.addProperty("previa", before);
			sink.accept(line);
			open.put(slot, new Open(id, signature, ref));
			// Sin nada elegido no habrá desenlace que esperar.
			if (chosen == null) end(slot, End.IMPOSIBLE, none);
		}
	}

	private static JsonElement json(Object value) {
		return switch (value) {
			case null -> JsonNull.INSTANCE;
			case JsonElement element -> element;
			case Boolean flag -> new com.google.gson.JsonPrimitive(flag);
			case Double number -> new com.google.gson.JsonPrimitive(Diffs.round(number));
			case Float number -> new com.google.gson.JsonPrimitive(Diffs.round(number));
			case Number number -> new com.google.gson.JsonPrimitive(number);
			case int[] ints -> Diffs.array(ints);
			case double[] doubles -> {
				JsonArray array = new JsonArray();
				for (double d : doubles) array.add(Diffs.round(d));
				yield array;
			}
			case Iterable<?> list -> {
				JsonArray array = new JsonArray();
				for (Object item : list) array.add(json(item));
				yield array;
			}
			default -> new com.google.gson.JsonPrimitive(value.toString());
		};
	}
}
