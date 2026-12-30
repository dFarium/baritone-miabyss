package dev.benchclient.simgame.body;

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
import java.util.List;
import java.util.zip.GZIPInputStream;

/** Contrasta las reglas del cuerpo con una grabación. Argumentos: carpeta de la corrida, worker y RTT en ticks. */
public final class BodyValidate {
	/** Ida del paquete con 245 ms de RTT (manifiesto de la corrida). */
	private static final long ONE_WAY_MS = 123;

	public static void main(String[] args) throws IOException {
		Path run = Path.of(args[0]);
		String worker = args[1];
		int rtt = args.length > 2 ? Integer.parseInt(args[2]) : 5;
		List<JsonObject> client = read(run.resolve("grabacion-" + worker + ".jsonl.gz"));
		List<JsonObject> server = read(run.resolve("grabacion-servidor.jsonl.gz"));
		System.out.println("== " + worker);
		hunger(client, server, worker);
		use(client, rtt);
		haste(client);
		lava(server, worker);
		thrown(server, worker);
	}

	private static void hunger(List<JsonObject> client, List<JsonObject> server, String worker) {
		List<JsonObject> ticks = client.stream().filter(l -> kind(l).equals("t")).toList();
		// Dos pasadas: desde el principio con cansancio 0, y contando desde la primera bajada observada.
		for (boolean synced : new boolean[] {false, true}) {
			Hunger hunger = new Hunger(10, 0, 0, Hunger.Difficulty.EASY);
			double[] at = null;
			int seen = 10, next = 0;
			boolean sprint = false, ground = true, on = !synced;
			int moves = 0, breaks = 0;
			float walked = 0, mined = 0;
			long lastDrop = -1;
			List<String> observed = new ArrayList<>(), predicted = new ArrayList<>(), sums = new ArrayList<>();
			for (JsonObject line : server) {
				String k = kind(line);
				long t = line.has("t") ? line.get("t").getAsLong() : 0;
				if (k.equals("b") && line.has("jug") && line.get("jug").getAsString().equals(worker) && line.get("por").getAsString().equals("rotura")) {
					if (on) hunger.mined();
					mined += 0.005F;
					breaks++;
				}
				if (!k.equals("tick")) continue;
				long ms = line.get("ms").getAsLong();
				while (next < ticks.size() && ticks.get(next).get("ms").getAsLong() <= ms - ONE_WAY_MS) {
					JsonObject c = ticks.get(next++);
					if (c.has("sprint")) sprint = c.get("sprint").getAsBoolean();
					if (c.has("suelo")) ground = c.get("suelo").getAsBoolean();
				}
				if (!line.has("j") || !line.getAsJsonObject("j").has(worker)) continue;
				JsonObject me = line.getAsJsonObject("j").getAsJsonObject(worker);
				if (me.has("pos")) {
					double x = me.getAsJsonArray("pos").get(0).getAsDouble(), z = me.getAsJsonArray("pos").get(2).getAsDouble();
					if (at != null) {
						float before = hunger.exhaustion();
						if (on) hunger.moved(x - at[0], z - at[1], ground, sprint);
						walked += hunger.exhaustion() - before;
						if (on && sprint && ground) moves++;
					}
					at = new double[] {x, z};
				}
				int food = me.has("comida") ? me.get("comida").getAsInt() : seen;
				int before = hunger.food();
				if (on) hunger.tick(20, 20);
				if (on && hunger.food() < before) predicted.add(t + "");
				if (food < seen) {
					observed.add(t + "");
					if (lastDrop >= 0) sums.add(String.format("%.3f (correr %.3f + picar %.3f)", walked + mined, walked, mined));
					lastDrop = t;
					walked = mined = 0;
					if (synced && !on) {
						on = true;
						hunger = new Hunger(food, 0, 0, Hunger.Difficulty.EASY);
					}
				} else if (food > seen) {
					// Comer se valida aparte; aquí solo se aplica para seguir.
					if (on) hunger.eat(food - seen, 6);
					lastDrop = -1;
				}
				seen = food;
			}
			System.out.printf("hambre %s: bajadas observadas en %s; previstas en %s; final comida %d, saturación %.1f; %d roturas%n",
				synced ? "desde la 1.ª bajada" : "desde cansancio 0", observed, predicted, hunger.food(), hunger.saturation(), breaks);
			if (synced) System.out.println("  cansancio acumulado entre bajadas observadas (regla: 4): " + sums);
		}
	}

	private static void use(List<JsonObject> client, int rtt) {
		int food = 10;
		float saturation = 0;
		List<long[]> changes = new ArrayList<>();
		List<Long> starts = new ArrayList<>();
		for (JsonObject line : client) {
			if (kind(line).equals("a") && line.get("accion").getAsString().equals("usar")) starts.add(line.get("t").getAsLong());
			if (kind(line).equals("t") && line.has("comida") && line.get("comida").getAsInt() > food) changes.add(new long[] {line.get("t").getAsLong(), line.get("comida").getAsInt()});
			if (kind(line).equals("t") && line.has("comida")) food = line.get("comida").getAsInt();
			if (kind(line).equals("t") && line.has("saturacion")) saturation = line.get("saturacion").getAsFloat();
		}
		for (long start : starts) {
			ItemUse use = new ItemUse();
			use.start(0, 32);
			long t = start;
			while (!use.tick()) t++;
			// El último tick contado es el 32.º: a lo del servidor se le suman ida y vuelta.
			t += rtt + 1;
			long at = t;
			System.out.printf("comer: empieza %d, previsto %d, observado %s%n", start, t,
				changes.stream().filter(c -> c[0] > start).findFirst().map(c -> c[0] + " (error " + (at - c[0]) + ", comida " + c[1] + ")").orElse("-"));
		}
		System.out.println("saturación final del cliente: " + saturation);
	}

	private static void haste(List<JsonObject> client) {
		Effects effects = new Effects();
		int lines = 0, wrong = 0, resyncs = 0;
		for (JsonObject line : client) {
			if (!kind(line).equals("t")) continue;
			effects.tick();
			if (!line.has("efectos")) continue;
			for (JsonElement e : line.getAsJsonArray("efectos")) {
				JsonObject o = e.getAsJsonObject();
				if (!o.get("id").getAsString().equals(Effects.HASTE)) continue;
				int ticks = o.get("ticks").getAsInt();
				Effects.Effect mine = effects.get(Effects.HASTE);
				if (mine == null) effects.apply(Effects.HASTE, 1, ticks);
				else {
					lines++;
					if (mine.ticks() != ticks) {
						wrong++;
						if (Math.abs(mine.ticks() - ticks) > 1) resyncs++;
						effects.clear();
						effects.apply(Effects.HASTE, 1, ticks);
					}
				}
			}
		}
		System.out.printf("prisa: %d ticks comparados, %d distintos (%d por más de 1)%n", lines, wrong, resyncs);
	}

	private static void lava(List<JsonObject> server, String worker) {
		for (JsonObject gone : server) {
			if (!kind(gone).equals("o-") || !gone.get("fin").getAsString().equals("quemado")) continue;
			int id = gone.get("id").getAsInt();
			long entered = -1;
			for (JsonObject line : server) {
				if (kind(line).equals("o") && line.get("id").getAsInt() == id && entered < 0 && line.has("pos")) {
					double y = line.getAsJsonArray("pos").get(1).getAsDouble();
					// La lava del banco está en la fila del suelo, y = 38.
					if (y < 38 + Lava.SOURCE_HEIGHT) entered = line.get("t").getAsLong();
				}
			}
			Lava.Burning burning = new Lava.Burning();
			long t = entered;
			while (!burning.touch()) t++;
			System.out.printf("lava: objeto %d entra en %d, previsto se va en %d, observado %d%n", id, entered, t, gone.get("t").getAsLong());
		}
	}

	private static void thrown(List<JsonObject> server, String worker) {
		float[] look = {0, 0};
		for (JsonObject line : server) {
			if (kind(line).equals("tick") && line.has("j") && line.getAsJsonObject("j").has(worker)) {
				JsonObject me = line.getAsJsonObject("j").getAsJsonObject(worker);
				if (me.has("mira")) look = new float[] {me.getAsJsonArray("mira").get(0).getAsFloat(), me.getAsJsonArray("mira").get(1).getAsFloat()};
			}
			if (!kind(line).equals("o+") || !line.has("jug") || !line.get("jug").getAsString().equals(worker)) continue;
			double[] mean = Thrown.mean(look[0], look[1]);
			System.out.printf("tirado: mira %.1f/%.1f, vel observada %s, media prevista [%.3f, %.3f, %.3f] (ruido máx. 0,02 / 0,1 / 0,02), espera %s%n",
				look[0], look[1], line.get("vel"), mean[0], mean[1], mean[2], line.get("retardo"));
		}
	}

	private static String kind(JsonObject line) {
		return line.get("k").getAsString();
	}

	private static List<JsonObject> read(Path file) throws IOException {
		try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8))) {
			return in.lines().filter(l -> !l.isBlank()).map(l -> JsonParser.parseString(l).getAsJsonObject()).toList();
		}
	}
}
