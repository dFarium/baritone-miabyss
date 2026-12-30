package dev.benchclient.sim.batch;

import java.util.Map;

/**
 * Una simulación de un mapa. Se llama desde varios hilos a la vez: todo su estado tiene que ser local. Misma semilla
 * y configuración, mismo resultado: así la traza de un mapa se obtiene repitiéndolo.
 */
public interface Simulation {
	/**
	 * @param config nombre → Double, Boolean o String. Lo que falte lo pone la simulación y lo declara en
	 *               {@link MapResult#used}.
	 * @param trace  null salvo al repetir un mapa para grabarlo tick a tick.
	 */
	MapResult run(long seed, Map<String, Object> config, Trace trace) throws Exception;

	interface Trace {
		/** Una línea JSON. */
		void line(String json);
	}
}
