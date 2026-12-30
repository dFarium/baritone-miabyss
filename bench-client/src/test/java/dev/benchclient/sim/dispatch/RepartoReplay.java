package dev.benchclient.sim.dispatch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * Rehace un `reparto.jsonl.gz`: de cada línea toma solo los sucesos (conexiones, estados de los workers y
 * asignaciones cerradas) y compara con lo grabado todo lo que el reparto decide. Uso:
 * `RepartoReplay <reparto.jsonl.gz> <columnas> <filas> <pisos>`.
 */
public final class RepartoReplay {
	public static void main(String[] args) throws IOException {
		List<JsonObject> recorded = new ArrayList<>();
		try (var in = new GZIPInputStream(Files.newInputStream(Path.of(args[0])))) {
			new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(l -> JsonParser.parseString(l).getAsJsonObject())
				.filter(o -> o.get("k").getAsString().equals("reparto")).forEach(recorded::add);
		}
		long[] now = {0};
		List<JsonObject> mine = new ArrayList<>();
		Plan.Box box = new Plan.Box(new Plan.Position(0, 0, 0), new Plan.Position(16 * Integer.parseInt(args[1]) - 1,
			5 * Integer.parseInt(args[3]) - 1, 16 * Integer.parseInt(args[2]) - 1));
		Dispatcher d = new Dispatcher(Dispatcher.Options.DEFAULT, new Dispatcher.Project(recorded.get(0).get("proyecto").getAsLong(),
			box, 5, 16, recorded.get(0).get("limite").getAsInt(), null, 34560, 34560, null), () -> now[0], mine::add);
		for (JsonElement w : recorded.get(0).getAsJsonArray("workers"))
			d.addWorker(w.getAsJsonObject().get("id").getAsLong(), w.getAsJsonObject().get("nombre").getAsString());
		int message = 0;
		for (JsonObject line : recorded) {
			now[0] = line.get("ms").getAsLong();
			List<Long> connected = new ArrayList<>();
			for (JsonElement e : line.getAsJsonArray("workers"))
				if (e.getAsJsonObject().get("conectado").getAsBoolean()) connected.add(e.getAsJsonObject().get("id").getAsLong());
			// Los latidos no se graban: se supone que ningún plazo venció salvo que la línea lo diga.
			for (JsonElement e : line.getAsJsonArray("cerradas")) {
				JsonObject c = e.getAsJsonObject();
				JsonObject body = new JsonObject();
				body.addProperty("blocksCleared", 0);
				boolean clean = true;
				for (JsonElement s : line.getAsJsonArray("sectores"))
					if (s.getAsJsonObject().get("sector").equals(c.get("sector")))
						clean = !s.getAsJsonObject().get("estado").getAsString().equals("pending");
				if (c.get("tipo").getAsString().equals("verify")) body.addProperty("clean", clean);
				String type = c.get("fin").getAsString().equals("stopped") ? "WorkerStopped" : "TaskCompleted";
				if (type.equals("WorkerStopped")) body.addProperty("reason", "stop");
				// La generación no está en el registro: se prueba hasta dar con la del sector.
				int generation = 0;
				long id = c.get("id").getAsLong();
				for (int g = 1; g <= 16 && generation == 0; g++) {
					var reply = d.handle(c.get("worker").getAsLong(), "c" + message++, message, type, body, id, g);
					if (reply.ok()) generation = g;
				}
				if (generation == 0) System.out.println("línea " + line.get("t") + ": no se pudo cerrar " + c);
			}
			for (JsonElement e : line.getAsJsonArray("workers")) {
				JsonObject w = e.getAsJsonObject();
				JsonObject body = new JsonObject();
				body.add("state", w.get("estado"));
				d.handle(w.get("id").getAsLong(), "s" + message++, message, "WorkerStateChanged", body, null, null);
			}
			d.dispatch(connected);
		}
		int different = 0, decisions = 0, chosen = 0, waits = 0;
		for (int i = 0; i < Math.max(recorded.size(), mine.size()); i++) {
			JsonObject a = i < recorded.size() ? recorded.get(i) : new JsonObject(), b = i < mine.size() ? mine.get(i) : new JsonObject();
			List<String> keys = new ArrayList<>();
			for (String key : a.keySet()) if (!a.get(key).equals(b.get(key))) keys.add(key);
			if (!keys.isEmpty() && different++ < 5) System.out.println("línea " + i + " difiere en " + keys);
			JsonArray list = a.has("decisiones") ? a.getAsJsonArray("decisiones") : new JsonArray();
			for (JsonElement e : list) {
				decisions++;
				if (e.getAsJsonObject().get("a").isJsonNull()) waits++;
				else chosen++;
			}
		}
		System.out.println("grabadas " + recorded.size() + ", rehechas " + mine.size() + ", distintas " + different
			+ "; decisiones " + decisions + " (" + chosen + " asignan, " + waits + " esperan)");
	}
}
