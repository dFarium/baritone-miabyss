package dev.benchclient;

import dev.benchclient.sim.batch.MapResult;
import java.util.LinkedHashMap;
import java.util.Map;

/** Una corrida y lo que cuesta: `FullSimRun semillas clave=valor...`. */
public final class FullSimRun {
	public static void main(String[] args) {
		Map<String, Object> config = new LinkedHashMap<>();
		for (int i = 1; i < args.length; i++) {
			String[] pair = args[i].split("=");
			config.put(pair[0], Double.parseDouble(pair[1]));
		}
		var threads = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
		var tail = new java.util.ArrayDeque<String>();
		for (int seed = Integer.getInteger("desde", 1); seed <= Integer.parseInt(args[0]); seed++) {
			long before = threads.getCurrentThreadAllocatedBytes(), began = System.nanoTime();
			try {
				MapResult r = new FullSim().run(seed, config, Boolean.getBoolean("cola") ? line -> {
					tail.add(line);
					if (tail.size() > 200000) tail.removeFirst();
				} : null);
				double seconds = (System.nanoTime() - began) / 1e9;
				long broken = r.blocks().values().stream().mapToLong(Long::longValue).sum();
				System.out.printf("semilla %d: %d ticks, %.1f s, %.0f ticks/s, %d MB asignados, rotos %d, minerales %d (sin picar %d), perdidos %s%n",
					seed, r.ticks(), seconds, r.ticks() / seconds, (threads.getCurrentThreadAllocatedBytes() - before) >> 20, broken, r.ores().size(),
					r.ores().stream().filter(o -> o.mined() < 0).count(), r.lost());
				if (seed == 1) System.out.println("  estados " + r.states() + "\n  métricas " + r.metrics());
			} catch (Throwable error) {
				System.out.println("semilla " + seed + ": " + error.toString().substring(0, Math.min(3000, error.toString().length())));
				int i0 = 0;
				for (String line : tail) if (line.contains("\"w\":1") && line.contains("\"of\"") && ++i0 >= 0) System.out.println("    cola " + line);
				StackTraceElement[] at = (error.getCause() == null ? error : error.getCause()).getStackTrace();
				for (int i = 0; i < Math.min(8, at.length); i++) System.out.println("    " + at[i]);
			}
		}
	}
}
