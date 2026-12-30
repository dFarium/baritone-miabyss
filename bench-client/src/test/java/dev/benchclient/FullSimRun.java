package dev.benchclient;

import dev.benchclient.sim.batch.MapResult;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Corridas completas y lo que cuestan: `FullSimRun semillas clave=valor...`, desde `-Ddesde` hasta `semillas`.
 * `-Djson=true`: cada resultado en una línea JSON; `-Dvivo=true`: la memoria viva de un mapa;
 * `-Dtraza=archivo`: cada tick y cada decisión (docs/19), también de la corrida que falla.
 */
public final class FullSimRun {
	public static void main(String[] args) {
		Map<String, Object> config = new LinkedHashMap<>();
		for (int i = 1; i < args.length; i++) {
			String[] pair = args[i].split("=", 2);
			try {
				config.put(pair[0], Double.parseDouble(pair[1]));
			} catch (NumberFormatException text) {
				config.put(pair[0], pair[1]);
			}
		}
		var threads = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
		var memory = java.lang.management.ManagementFactory.getMemoryMXBean();
		int from = Integer.getInteger("desde", 1), to = Integer.parseInt(args[0]);
		long[] peak = {0, 0};
		if (Boolean.getBoolean("vivo")) {
			// La base: el juego ya arrancado y ningún mapa en marcha.
			new FullSim().run(from, config, null);
			System.gc();
			peak[0] = memory.getHeapMemoryUsage().getUsed();
			Thread sampler = new Thread(() -> {
				while (true) {
					System.gc();
					peak[1] = Math.max(peak[1], memory.getHeapMemoryUsage().getUsed());
					try {
						Thread.sleep(50);
					} catch (InterruptedException end) {
						return;
					}
				}
			});
			sampler.setDaemon(true);
			sampler.start();
		}
		for (int seed = from; seed <= to; seed++) {
			long before = threads.getCurrentThreadAllocatedBytes(), began = System.nanoTime();
			String path = System.getProperty("traza");
			try (var trace = path == null ? null : new java.io.PrintWriter(path, java.nio.charset.StandardCharsets.UTF_8)) {
				MapResult r = new FullSim().run(seed, config, trace == null ? null : trace::println);
				double seconds = (System.nanoTime() - began) / 1e9;
				long mb = (threads.getCurrentThreadAllocatedBytes() - before) >> 20;
				long broken = r.blocks().values().stream().mapToLong(Long::longValue).sum();
				if (Boolean.getBoolean("json")) {
					var line = new com.google.gson.Gson().toJsonTree(Map.of("semilla", seed, "ticks", r.ticks(), "segundos", seconds, "mb", mb,
						"rotos", broken, "estados", r.states(), "metricas", r.metrics(), "perdidos", r.lost()));
					System.out.println(line);
					continue;
				}
				System.out.printf("semilla %d: %d ticks, %.1f s, %.0f ticks/s, %d MB asignados, rotos %d, minerales %d (sin picar %d), perdidos %s%n",
					seed, r.ticks(), seconds, r.ticks() / seconds, mb, broken, r.ores().size(), r.ores().stream().filter(o -> o.mined() < 0).count(),
					r.lost());
				if (seed == from) System.out.println("  estados " + r.states() + "\n  métricas " + r.metrics());
			} catch (Throwable error) {
				System.out.println("semilla " + seed + ": " + error.toString().substring(0, Math.min(3000, error.toString().length())));
				Throwable root = error;
				while (root.getCause() != null) root = root.getCause();
				StackTraceElement[] at = root.getStackTrace();
				System.out.println("    " + root);
				for (int i = 0; i < Math.min(12, at.length); i++) System.out.println("    " + at[i]);
			}
		}
		if (Boolean.getBoolean("vivo")) System.out.println("memoria viva de un mapa (muestreada): " + ((peak[1] - peak[0]) >> 20) + " MB sobre una base de "
			+ (peak[0] >> 20) + " MB");
	}
}
