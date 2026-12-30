package dev.benchclient.sim.batch.tool;

import dev.benchclient.sim.batch.MapResult;
import dev.benchclient.sim.batch.Simulation;
import dev.benchclient.sim.batch.Sweep;
import dev.benchclient.sim.ore.SplitMix;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.zip.GZIPOutputStream;

/**
 * Corre una tanda: todas las variantes sobre las mismas semillas, descarte por mitades sucesivas, confirmación con
 * las semillas reservadas, límite de tiempo y de bytes. Ver {@link Sweep} para la definición.
 *
 * <p>Carpeta de salida, legible desde Node con `zlib` y `JSON.parse`. Cada archivo se escribe aparte y se renombra,
 * así que lo que existe está entero aunque la tanda se corte.
 * <ul>
 * <li>`variantes.json`: {version, variantes: [configuración completa], usados: {variante: valores leídos}}
 * <li>`parte-NNNNN.jsonl.gz`: un mapa por línea. {v: variante, f: "opt"|"conf", s: semilla, t: ticks,
 *     e: {estado: ticks}, b: {bloque: n}, p: {objeto perdido: n}, m: {métrica: valor},
 *     o: [[x, y, z, tipo, zona, altura, profundidad, distancia, tickAparece, tickPicado, coste]]},
 *     con zona 0 interior, 1 pared, 2 esquina, 3 suelo. Un fallo: {v, f, s, error}
 * <li>`resumen.json` y `resumen.txt`
 * <li>`trazas/&lt;variante>-&lt;semilla>.jsonl.gz`: tick a tick de los peores mapas y de una muestra
 * </ul>
 */
public final class Batch {
	/** Las semillas de confirmar están lejos de las de optimizar, y ambas caben exactas en un número de JavaScript. */
	public static final long CONFIRM_SEEDS = 1L << 40;

	public record Progress(String phase, int variants, int done, int total, int failed, long bytes, double seconds) {}

	private static final Gson GSON = new Gson();
	private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

	private final Simulation simulation;
	private final Sweep sweep;
	private final Path directory;
	private final String version;
	private final Consumer<Progress> progress;
	private volatile boolean stopped;

	private final Map<String, Integer> metricIds = new ConcurrentHashMap<>();
	private final Map<Integer, Map<String, Object>> used = new ConcurrentHashMap<>();
	/** Por variante y conjunto de semillas: semilla → métricas. */
	private final List<Map<Long, double[]>> explored = new ArrayList<>(), confirmed = new ArrayList<>();
	private final List<Map<Long, String>> failures = new ArrayList<>();

	private final StringBuilder buffer = new StringBuilder();
	private int parts;
	private long bytes;
	private long byteCap;
	private boolean full;
	private long started;

	public Batch(Simulation simulation, Sweep sweep, Path directory, String version, Consumer<Progress> progress) {
		this.simulation = simulation;
		this.sweep = sweep;
		this.directory = directory;
		this.version = version;
		this.progress = progress;
		for (int i = 0; i < sweep.variants().size(); i++) {
			explored.add(new ConcurrentHashMap<>());
			confirmed.add(new ConcurrentHashMap<>());
			failures.add(new ConcurrentHashMap<>());
		}
	}

	/** Parada limpia: se terminan los mapas en curso y se escribe el resumen. Desde cualquier hilo. */
	public void stop() {
		stopped = true;
	}

	/** @return el contenido de `resumen.json`. */
	public Map<String, Object> run() throws IOException, InterruptedException {
		Files.createDirectories(directory);
		started = System.nanoTime();
		writeVariants();
		List<Integer> alive = new ArrayList<>();
		for (int i = 0; i < sweep.variants().size(); i++) alive.add(i);
		boolean comparing = alive.size() > 1;
		List<Map<String, Object>> rounds = new ArrayList<>();

		// Se guarda un cuarto del tiempo y de los bytes para confirmar; el 10 % de los bytes, para trazas y resumen.
		double exploreSeconds = comparing && sweep.confirmSeeds() > 0 ? sweep.seconds() * 0.75 : sweep.seconds();
		byteCap = (long) (sweep.bytes() * (comparing && sweep.confirmSeeds() > 0 ? 0.65 : 0.9));
		int from = 0, to = comparing ? sweep.initialSeeds() : sweep.maxSeeds();
		while (true) {
			phase("opt", alive, 0, from, to, explored, exploreSeconds);
			rounds.add(Map.of("semillas", to, "variantes", List.copyOf(alive)));
			if (!comparing || to >= sweep.maxSeeds() || alive.size() <= sweep.best() + 1 || exhausted(exploreSeconds)) break;
			List<Integer> ranked = rank(alive, explored);
			int keep = Math.max(sweep.best(), (int) Math.ceil((alive.size() - 1) / (double) sweep.factor()));
			alive = new ArrayList<>(List.of(0));
			alive.addAll(ranked.subList(0, Math.min(keep, ranked.size())));
			from = to;
			to = (int) Math.min(sweep.maxSeeds(), (long) to * sweep.factor());
		}

		List<Integer> finalists = new ArrayList<>(List.of(0));
		if (comparing) {
			List<Integer> ranked = rank(alive, explored);
			finalists.addAll(ranked.subList(0, Math.min(sweep.best(), ranked.size())));
			byteCap = (long) (sweep.bytes() * 0.9);
			full = false;
			phase("conf", finalists, CONFIRM_SEEDS, 0, sweep.confirmSeeds(), confirmed, sweep.seconds());
		}
		flush();

		Map<String, Object> summary = summary(alive, finalists, rounds);
		write("resumen.json", PRETTY.toJson(summary).getBytes(StandardCharsets.UTF_8));
		write("resumen.txt", text(summary).getBytes(StandardCharsets.UTF_8));
		writeVariants();
		traces(finalists);
		return summary;
	}

	private boolean exhausted(double seconds) {
		return stopped || full || (System.nanoTime() - started) / 1e9 >= seconds;
	}

	/** Las semillas van por fuera y las variantes por dentro: si se corta, quedan emparejadas. */
	private void phase(String phase, List<Integer> variants, long base, int from, int to,
		List<Map<Long, double[]>> results, double seconds) throws InterruptedException {
		int total = Math.max(0, to - from) * variants.size();
		AtomicInteger next = new AtomicInteger(), done = new AtomicInteger(), failed = new AtomicInteger();
		List<Thread> threads = new ArrayList<>();
		for (int i = 0; i < sweep.threads(); i++) threads.add(Thread.ofPlatform().name("tanda-" + i).start(() -> {
			while (!exhausted(seconds)) {
				int job = next.getAndIncrement();
				if (job >= total) return;
				int variant = variants.get(job % variants.size());
				long seed = base + from + job / variants.size();
				one(phase, variant, seed, results, failed);
				done.incrementAndGet();
			}
		}));
		long last = System.nanoTime();
		for (Thread thread : threads) {
			while (!thread.join(java.time.Duration.ofMillis(200))) {
				if (System.nanoTime() - last < 5e9) continue;
				last = System.nanoTime();
				report(phase, variants.size(), done.get(), total, failed.get());
			}
		}
		report(phase, variants.size(), done.get(), total, failed.get());
	}

	private void report(String phase, int variants, int done, int total, int failed) {
		progress.accept(new Progress(phase, variants, done, total, failed, bytes, (System.nanoTime() - started) / 1e9));
	}

	private void one(String phase, int variant, long seed, List<Map<Long, double[]>> results, AtomicInteger failed) {
		Map<String, Object> line = new LinkedHashMap<>();
		line.put("v", variant);
		line.put("f", phase);
		line.put("s", seed);
		double[] row = null;
		try {
			MapResult r = simulation.run(seed, sweep.variants().get(variant), null);
			used.putIfAbsent(variant, r.used());
			row = row(r);
			line.put("t", r.ticks());
			line.put("e", r.states());
			line.put("b", r.blocks());
			line.put("p", r.lost());
			line.put("m", r.metrics());
			line.put("o", r.ores().stream().map(o -> new Object[] {o.x(), o.y(), o.z(), o.type(), o.zone().ordinal(),
				o.height(), o.depth(), Math.rint(o.distance() * 100) / 100, o.appeared(), o.mined(),
				Math.rint(o.cost() * 100) / 100}).toList());
		} catch (Exception | AssertionError | StackOverflowError error) {
			failed.incrementAndGet();
			line.put("error", error.toString());
			failures.get(variant).put(seed, error.toString());
		}
		String json = GSON.toJson(line);
		synchronized (buffer) {
			if (full) return;
			buffer.append(json).append('\n');
			// El mapa cuenta para el informe aunque su línea acabe sin caber: ya se simuló.
			if (row != null) results.get(variant).put(seed, row);
			if (buffer.length() >= Math.min(1 << 20, Math.max(4096, byteCap / 4))) flush();
		}
	}

	private void flush() {
		synchronized (buffer) {
			if (buffer.isEmpty()) return;
			byte[] packed = gzip(buffer.toString());
			buffer.setLength(0);
			// Nunca se pasa del tope: el trozo que no cabe se descarta y la fase termina.
			if (bytes + packed.length > byteCap) {
				full = true;
				return;
			}
			write(String.format("parte-%05d.jsonl.gz", parts++), packed);
			bytes += packed.length;
		}
	}

	private static byte[] gzip(String text) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream zip = new GZIPOutputStream(out)) {
			zip.write(text.getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return out.toByteArray();
	}

	private void write(String name, byte[] content) {
		try {
			Path target = directory.resolve(name), temporary = directory.resolve(name + ".tmp");
			Files.createDirectories(target.getParent());
			Files.write(temporary, content);
			Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private void writeVariants() {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("version", version);
		out.put("variantes", sweep.variants());
		out.put("usados", new TreeMap<>(used));
		write("variantes.json", PRETTY.toJson(out).getBytes(StandardCharsets.UTF_8));
	}

	private int id(String metric) {
		Integer id = metricIds.get(metric);
		if (id != null) return id;
		synchronized (metricIds) {
			return metricIds.computeIfAbsent(metric, k -> metricIds.size());
		}
	}

	/** Las métricas de un mapa en un vector; NaN donde no aplica (por ejemplo, el coste de una zona sin mineral). */
	private double[] row(MapResult r) {
		Map<String, Double> m = new LinkedHashMap<>();
		m.put("ticks", (double) r.ticks());
		long blocks = r.blocks().values().stream().mapToLong(Long::longValue).sum();
		m.put("bloques", (double) blocks);
		m.put("bloquesPorTick", r.ticks() == 0 ? 0 : (double) blocks / r.ticks());
		m.put("perdidos", (double) r.lost().values().stream().mapToLong(Long::longValue).sum());
		m.put("minerales", (double) r.ores().size());
		m.put("mineralesSinPicar", (double) r.ores().stream().filter(o -> o.mined() < 0).count());
		r.states().forEach((k, v) -> m.put("estado." + k, (double) v));
		r.blocks().forEach((k, v) -> m.put("bloques." + k, (double) v));
		r.lost().forEach((k, v) -> m.put("perdidos." + k, (double) v));
		Map<String, double[]> groups = new LinkedHashMap<>();
		for (MapResult.Ore o : r.ores())
			for (String key : new String[] {"tipo." + o.type(), "zona." + o.zone()}) {
				double[] g = groups.computeIfAbsent(key, k -> new double[2]);
				g[0]++;
				g[1] += o.cost();
			}
		groups.forEach((k, g) -> {
			m.put("minerales." + k, g[0]);
			m.put("coste." + k, g[1] / g[0]);
		});
		m.putAll(r.metrics());
		m.keySet().forEach(this::id);
		double[] row = new double[metricIds.size()];
		Arrays.fill(row, Double.NaN);
		m.forEach((k, v) -> row[id(k)] = v);
		return row;
	}

	private double[] column(Map<Long, double[]> rows, List<Long> seeds, String metric) {
		Integer id = metricIds.get(metric);
		// Un contador que no salió en un mapa vale 0; un coste sin casos no vale nada.
		double absent = metric.startsWith("coste.") ? Double.NaN : 0;
		return seeds.stream().mapToDouble(s -> {
			double[] row = rows.get(s);
			double v = id == null || id >= row.length ? Double.NaN : row[id];
			return Double.isNaN(v) ? absent : v;
		}).toArray();
	}

	private static double mean(double[] v) {
		return Arrays.stream(v).filter(x -> !Double.isNaN(x)).average().orElse(Double.NaN);
	}

	private static Map<String, Object> stats(double[] values) {
		double[] v = Arrays.stream(values).filter(x -> !Double.isNaN(x)).sorted().toArray();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("n", v.length);
		if (v.length == 0) return out;
		double mean = mean(v);
		out.put("media", mean);
		out.put("desviacion", deviation(v, mean));
		for (int p : new int[] {5, 50, 95, 99}) out.put("p" + p, v[(int) Math.min(v.length - 1, Math.round(p / 100.0 * (v.length - 1)))]);
		out.put("min", v[0]);
		out.put("max", v[v.length - 1]);
		return out;
	}

	private static double deviation(double[] v, double mean) {
		return v.length < 2 ? 0 : Math.sqrt(Arrays.stream(v).map(x -> (x - mean) * (x - mean)).sum() / (v.length - 1));
	}

	/** Diferencia mapa a mapa contra la referencia, sobre las semillas que ambas completaron. */
	private Map<String, Object> paired(Map<Long, double[]> variant, Map<Long, double[]> reference) {
		List<Long> seeds = variant.keySet().stream().filter(reference::containsKey).sorted().toList();
		double[] a = column(variant, seeds, sweep.metric()), b = column(reference, seeds, sweep.metric());
		double[] d = new double[a.length];
		int wins = 0;
		for (int i = 0; i < d.length; i++) {
			d[i] = a[i] - b[i];
			if (sweep.maximize() ? d[i] > 0 : d[i] < 0) wins++;
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("mapas", d.length);
		if (d.length == 0) return out;
		double mean = mean(d);
		// Aproximación de la t de Student al 95 %.
		double half = d.length < 2 ? Double.POSITIVE_INFINITY : (1.96 + 2.4 / (d.length - 1)) * deviation(d, mean) / Math.sqrt(d.length);
		out.put("diferencia", mean);
		out.put("ic95", new double[] {mean - half, mean + half});
		out.put("gana", wins);
		return out;
	}

	private boolean feasible(int variant, Map<Long, double[]> rows) {
		// Una variante que falla en algún mapa no puede ganar: sus medias dejan fuera justo esos mapas.
		if (rows.isEmpty() || !failures.get(variant).isEmpty()) return false;
		List<Long> seeds = List.copyOf(rows.keySet());
		return sweep.limits().stream().allMatch(l -> {
			double m = mean(column(rows, seeds, l.metric()));
			return m >= l.min() && m <= l.max();
		});
	}

	/** Las variantes distintas de la referencia, de mejor a peor; las que incumplen, al final. */
	private List<Integer> rank(List<Integer> alive, List<Map<Long, double[]>> results) {
		Map<Integer, Double> score = new LinkedHashMap<>();
		for (int v : alive) {
			if (v == 0) continue;
			Object d = paired(results.get(v), results.get(0)).get("diferencia");
			double s = d == null ? Double.NEGATIVE_INFINITY : (sweep.maximize() ? 1 : -1) * (double) d;
			score.put(v, Double.isNaN(s) ? Double.NEGATIVE_INFINITY : s);
		}
		return score.keySet().stream().sorted(Comparator.<Integer, Boolean>comparing(v -> !feasible(v, results.get(v)))
			.thenComparing(v -> -score.get(v)).thenComparing(v -> v)).toList();
	}

	private Map<String, Object> summary(List<Integer> alive, List<Integer> finalists, List<Map<String, Object>> rounds) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("version", version);
		out.put("objetivo", Map.of("metrica", sweep.metric(), "sentido", sweep.maximize() ? "max" : "min"));
		out.put("restricciones", sweep.limits().stream().map(Object::toString).toList());
		out.put("aviso", "Elegir la mejor entre muchas variantes infla su ventaja: la cifra que vale es la de confirmación.");
		out.put("segundos", (System.nanoTime() - started) / 1e9);
		out.put("bytes", bytes);
		out.put("parada", stopped ? "pedida" : full ? "tope de bytes" : (System.nanoTime() - started) / 1e9 >= sweep.seconds() ? "tope de tiempo" : "completa");
		out.put("rondas", rounds);
		out.put("orden", ranking(alive.size() > 1 ? rank(alive, explored) : List.of(), explored, finalists));
		out.put("confirmacion", ranking(finalists.size() > 1 ? rank(finalists, confirmed) : List.of(), confirmed, finalists));
		return out;
	}

	private List<Map<String, Object>> ranking(List<Integer> ranked, List<Map<Long, double[]>> results, List<Integer> finalists) {
		List<Integer> all = new ArrayList<>(List.of(0));
		all.addAll(ranked);
		List<Map<String, Object>> out = new ArrayList<>();
		for (int v : all) {
			Map<Long, double[]> rows = results.get(v);
			List<Long> seeds = rows.keySet().stream().sorted().toList();
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("variante", v);
			entry.put("config", sweep.variants().get(v));
			entry.put("usados", used.get(v));
			entry.put("mapas", seeds.size());
			entry.put("fallos", failures.get(v).size());
			entry.put("ejemplosDeFallo", failures.get(v).entrySet().stream().limit(5).map(e -> e.getKey() + ": " + e.getValue()).toList());
			entry.put("cumple", feasible(v, rows));
			entry.put("contraReferencia", v == 0 ? null : paired(rows, results.get(0)));
			// El detalle por métrica solo de las que llegaron al final: con cientos de variantes pesaría demasiado.
			if (finalists.contains(v)) {
				Map<String, Object> metrics = new TreeMap<>();
				for (String metric : metricIds.keySet()) metrics.put(metric, stats(column(rows, seeds, metric)));
				entry.put("metricas", metrics);
				int sign = sweep.maximize() ? 1 : -1;
				double[] goal = column(rows, seeds, sweep.metric());
				entry.put("peores", java.util.stream.IntStream.range(0, seeds.size()).boxed()
					.sorted(Comparator.comparingDouble(i -> sign * goal[i])).limit(sweep.worst())
					.map(i -> Map.of("semilla", seeds.get(i), "valor", goal[i])).toList());
			}
			out.add(entry);
		}
		return out;
	}

	@SuppressWarnings("unchecked")
	private String text(Map<String, Object> summary) {
		StringBuilder out = new StringBuilder("Objetivo: " + (sweep.maximize() ? "maximizar " : "minimizar ") + sweep.metric()
			+ "\nParada: " + summary.get("parada") + "\nAVISO: " + summary.get("aviso") + "\n");
		for (String section : new String[] {"confirmacion", "orden"}) {
			out.append('\n').append(section).append('\n');
			for (Map<String, Object> e : (List<Map<String, Object>>) summary.get(section)) {
				List<Long> seeds = new ArrayList<>((section.equals("orden") ? explored : confirmed).get((int) e.get("variante")).keySet());
				double m = mean(column((section.equals("orden") ? explored : confirmed).get((int) e.get("variante")), seeds, sweep.metric()));
				out.append("  #").append(e.get("variante")).append(" media ").append(m).append(" mapas ").append(e.get("mapas"))
					.append(" fallos ").append(e.get("fallos")).append((boolean) e.get("cumple") ? "" : " INCUMPLE");
				Map<String, Object> p = (Map<String, Object>) e.get("contraReferencia");
				if (p != null && p.containsKey("diferencia"))
					out.append(" dif ").append(p.get("diferencia")).append(" ic95 ").append(Arrays.toString((double[]) p.get("ic95")))
						.append(" gana ").append(p.get("gana")).append('/').append(p.get("mapas"));
				out.append(' ').append(GSON.toJson(e.get("config"))).append('\n');
			}
		}
		return out.toString();
	}

	/** Se repiten desde su semilla los peores mapas y una muestra, ahora grabando. */
	private void traces(List<Integer> finalists) {
		SplitMix random = new SplitMix(sweep.sweepSeed());
		for (int v : finalists.subList(0, Math.min(2, finalists.size()))) {
			List<Long> seeds = new ArrayList<>(explored.get(v).keySet().stream().sorted().toList());
			double[] goal = column(explored.get(v), seeds, sweep.metric());
			int sign = sweep.maximize() ? 1 : -1;
			List<Long> chosen = new ArrayList<>(java.util.stream.IntStream.range(0, seeds.size()).boxed()
				.sorted(Comparator.comparingDouble(i -> sign * goal[i])).limit(sweep.worst()).map(seeds::get).toList());
			for (int i = 0; i < sweep.sample() && !seeds.isEmpty(); i++) chosen.add(seeds.get(random.nextInt(seeds.size())));
			for (long seed : chosen.stream().distinct().toList()) {
				if (stopped) return;
				StringBuilder trace = new StringBuilder();
				try {
					simulation.run(seed, sweep.variants().get(v), line -> trace.append(line).append('\n'));
				} catch (Exception error) {
					trace.append(GSON.toJson(Map.of("error", error.toString()))).append('\n');
				}
				if (trace.isEmpty()) continue;
				byte[] packed = gzip(trace.toString());
				if (bytes + packed.length > sweep.bytes() * 0.98) return;
				write("trazas/" + v + "-" + seed + ".jsonl.gz", packed);
				bytes += packed.length;
			}
		}
	}

	/** `Batch <tanda.json> <carpeta> <clase de Simulation> [versión]`: sin recompilar para probar otra variante. */
	public static void main(String[] args) throws Exception {
		Simulation simulation = (Simulation) Class.forName(args[2]).getDeclaredConstructor().newInstance();
		Sweep sweep = Sweep.parse(JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject());
		Batch batch = new Batch(simulation, sweep, Path.of(args[1]), args.length > 3 ? args[3] : "sin-version",
			p -> System.out.printf("%s: %d/%d mapas, %d variantes, %d fallos, %.1f MB, %.0f s%n", p.phase(), p.done(),
				p.total(), p.variants(), p.failed(), p.bytes() / 1048576.0, p.seconds()));
		Thread main = Thread.currentThread();
		// Con Ctrl+C se pide parar y se espera a que quede escrito el resumen.
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			batch.stop();
			try {
				main.join(30_000);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		}));
		batch.run();
		System.out.println(Files.readString(Path.of(args[1]).resolve("resumen.txt")));
	}
}
