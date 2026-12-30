package dev.benchclient.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * La traza del tick en curso (docs/19-traza.md): solo anota, nada del worker la consulta para decidir. Apagada, que es
 * como queda sin runner, cada apunte no hace nada.
 */
public final class Trace {
	public enum Do {
		MINA_PIEDRA, MINA_MINERAL, MINA_SERVIDOR, MINA_RITMO, MINA_BUSCA,
		MUEVE_CARRIL, MUEVE_BAJA, MUEVE_SECTOR, MUEVE_VUELTA, MUEVE_DEPOSITO, MUEVE_COFRES, MUEVE_CUARTO,
		OBJETO_CAMINO, OBJETO_ESPERA, OBJETO_FINAL_CAMINO, OBJETO_FINAL_ESPERA,
		PARED_BUSCA, PARED_CAMINO, PARED_MINA, PARED_PARCHA, PARED_RECOGE, PARED_ESPERA,
		DEPO_COFRE, DEPO_MESA, DEPO_LAVA, DEPO_MOCHILA, DEPO_PICOS, DEPO_COMIDA, DEPO_POCIONES, DEPO_COLA,
		COME, BEBE,
		REPASO_CAMINO, REPASO_MIRA,
		ESPERA_SECTOR, ESPERA_CUARTO, ESPERA_OTRO, OTRO;

		private final String text = name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');

		/** Como se escribe en la línea del tick. */
		public String text() {
			return text;
		}
	}

	/** Un destino recién elegido entre `n` candidatos; `all` lleva los más cercanos, con el elegido dentro. */
	public record Choice(String of, double[] to, int n, List<double[]> all) {}

	/** Candidatos que se escriben como mucho. */
	static final int CANDIDATES = 24;



	/** Cada hilo lleva la suya: puede haber muchas simulaciones a la vez. */
	private static final class Local {
		final Map<String, Object> chosen = new HashMap<>();
		final ArrayDeque<Choice> choices = new ArrayDeque<>();
		boolean on;
		Do state = Do.OTRO;
		boolean struck;
		boolean wall;
		boolean walk;
		int[] block;
		double[] goal;
		Integer item;
	}

	private static final ThreadLocal<Local> LOCAL = ThreadLocal.withInitial(Local::new);

	private Trace() {}

	public static void enable(boolean enabled) {
		Local here = LOCAL.get();
		here.on = enabled;
		here.chosen.clear();
		here.choices.clear();
		begin();
	}

	public static boolean on() {
		Local here = LOCAL.get();
		return here.on;
	}

	/** Al empezar cada tick: nada se arrastra del anterior. */
	public static void begin() {
		Local here = LOCAL.get();
		here.state = Do.OTRO;
		here.struck = false;
		here.wall = false;
		here.walk = false;
		here.block = null;
		here.goal = null;
		here.item = null;
	}

	/** Manda el último apunte, salvo que ya se haya golpeado un bloque. */
	public static void state(Do next) {
		Local here = LOCAL.get();
		if (here.on && !here.struck) here.state = next;
	}

	/** Lo que se golpee en lo que queda del tick es de la pared. */
	public static void wall() {
		Local here = LOCAL.get();
		if (here.on) here.wall = true;
	}

	public static void strike(int x, int y, int z, boolean ore) {
		Local here = LOCAL.get();
		if (!here.on) return;
		here.state = here.wall ? Do.PARED_MINA : ore ? Do.MINA_MINERAL : Do.MINA_PIEDRA;
		here.struck = true;
		here.block = new int[] {x, y, z};
	}

	/** El bloque al que se apunta o donde se pone; el golpeado tiene preferencia. */
	public static void block(int x, int y, int z) {
		Local here = LOCAL.get();
		if (here.on && !here.struck) here.block = new int[] {x, y, z};
	}

	public static void goal(double x, double y, double z) {
		Local here = LOCAL.get();
		if (here.on) here.goal = new double[] {x, y, z};
	}

	public static void item(int id) {
		Local here = LOCAL.get();
		if (here.on) here.item = id;
	}

	/** Cambia el destino de ese tipo; solo entonces merece la pena reunir los candidatos. */
	public static boolean chooses(String of, Object target) {
		Local here = LOCAL.get();
		return here.on && !target.equals(here.chosen.put(of, target));
	}

	/** Empieza otro viaje: repetir destino vuelve a ser una elección. */
	public static void forget(String of) {
		Local here = LOCAL.get();
		here.chosen.remove(of);
	}

	/** `others`: los candidatos que no se eligieron; `x`, `y`, `z`: dónde está el jugador. */
	public static void choice(String of, double[] to, List<double[]> others, double x, double y, double z) {
		Local here = LOCAL.get();
		if (!here.on) return;
		List<double[]> near = new ArrayList<>(others);
		near.sort(Comparator.comparingDouble(p -> (p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y) + (p[2] - z) * (p[2] - z)));
		List<double[]> all = new ArrayList<>(near.subList(0, Math.min(near.size(), CANDIDATES - 1)));
		all.addFirst(to);
		here.choices.add(new Choice(of, rounded(to), others.size() + 1, all.stream().map(Trace::rounded).toList()));
	}

	/** La elección que toca escribir en este tick, o null: van de una en una. */
	public static Choice takeChoice() {
		Local here = LOCAL.get();
		return here.choices.poll();
	}

	private static double[] rounded(double[] p) {
		return new double[] {Math.round(p[0] * 10) / 10.0, Math.round(p[1] * 10) / 10.0, Math.round(p[2] * 10) / 10.0};
	}

	/** Al final del tick, ya sabiendo si se camina: lo que se definía por estar parado pasa a ser camino. */
	public static void finish(boolean walking) {
		Local here = LOCAL.get();
		if (!here.on) return;
		here.walk = walking;
		if (!walking) return;
		if (here.state == Do.MINA_SERVIDOR || here.state == Do.MINA_RITMO || here.state == Do.MINA_BUSCA) here.state = Do.MUEVE_CARRIL;
		else if (here.state == Do.REPASO_MIRA) here.state = Do.REPASO_CAMINO;
	}

	public static Do current() {
		Local here = LOCAL.get();
		return here.state;
	}

	public static boolean struck() {
		Local here = LOCAL.get();
		return here.struck;
	}

	public static boolean walk() {
		Local here = LOCAL.get();
		return here.walk;
	}

	public static int[] block() {
		Local here = LOCAL.get();
		return here.block;
	}

	public static double[] goal() {
		Local here = LOCAL.get();
		return here.goal;
	}

	public static Integer item() {
		Local here = LOCAL.get();
		return here.item;
	}
}
