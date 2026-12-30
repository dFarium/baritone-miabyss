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

	/** Lo último elegido de cada tipo, y las elecciones por escribir: esto dura más que un tick. */
	private static final Map<String, Object> chosen = new HashMap<>();
	private static final ArrayDeque<Choice> choices = new ArrayDeque<>();

	private static boolean on;
	private static Do state = Do.OTRO;
	private static boolean struck;
	private static boolean wall;
	private static boolean walk;
	private static int[] block;
	private static double[] goal;
	private static Integer item;

	private Trace() {}

	public static void enable(boolean enabled) {
		on = enabled;
		chosen.clear();
		choices.clear();
		begin();
	}

	public static boolean on() {
		return on;
	}

	/** Al empezar cada tick: nada se arrastra del anterior. */
	public static void begin() {
		state = Do.OTRO;
		struck = false;
		wall = false;
		walk = false;
		block = null;
		goal = null;
		item = null;
	}

	/** Manda el último apunte, salvo que ya se haya golpeado un bloque. */
	public static void state(Do next) {
		if (on && !struck) state = next;
	}

	/** Lo que se golpee en lo que queda del tick es de la pared. */
	public static void wall() {
		if (on) wall = true;
	}

	public static void strike(int x, int y, int z, boolean ore) {
		if (!on) return;
		state = wall ? Do.PARED_MINA : ore ? Do.MINA_MINERAL : Do.MINA_PIEDRA;
		struck = true;
		block = new int[] {x, y, z};
	}

	/** El bloque al que se apunta o donde se pone; el golpeado tiene preferencia. */
	public static void block(int x, int y, int z) {
		if (on && !struck) block = new int[] {x, y, z};
	}

	public static void goal(double x, double y, double z) {
		if (on) goal = new double[] {x, y, z};
	}

	public static void item(int id) {
		if (on) item = id;
	}

	/** Cambia el destino de ese tipo; solo entonces merece la pena reunir los candidatos. */
	public static boolean chooses(String of, Object target) {
		return on && !target.equals(chosen.put(of, target));
	}

	/** Empieza otro viaje: repetir destino vuelve a ser una elección. */
	public static void forget(String of) {
		chosen.remove(of);
	}

	/** `others`: los candidatos que no se eligieron; `x`, `y`, `z`: dónde está el jugador. */
	public static void choice(String of, double[] to, List<double[]> others, double x, double y, double z) {
		if (!on) return;
		List<double[]> near = new ArrayList<>(others);
		near.sort(Comparator.comparingDouble(p -> (p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y) + (p[2] - z) * (p[2] - z)));
		List<double[]> all = new ArrayList<>(near.subList(0, Math.min(near.size(), CANDIDATES - 1)));
		all.addFirst(to);
		choices.add(new Choice(of, rounded(to), others.size() + 1, all.stream().map(Trace::rounded).toList()));
	}

	/** La elección que toca escribir en este tick, o null: van de una en una. */
	public static Choice takeChoice() {
		return choices.poll();
	}

	private static double[] rounded(double[] p) {
		return new double[] {Math.round(p[0] * 10) / 10.0, Math.round(p[1] * 10) / 10.0, Math.round(p[2] * 10) / 10.0};
	}

	/** Al final del tick, ya sabiendo si se camina: lo que se definía por estar parado pasa a ser camino. */
	public static void finish(boolean walking) {
		if (!on) return;
		walk = walking;
		if (!walking) return;
		if (state == Do.MINA_SERVIDOR || state == Do.MINA_RITMO || state == Do.MINA_BUSCA) state = Do.MUEVE_CARRIL;
		else if (state == Do.REPASO_MIRA) state = Do.REPASO_CAMINO;
	}

	public static Do current() {
		return state;
	}

	public static boolean struck() {
		return struck;
	}

	public static boolean walk() {
		return walk;
	}

	public static int[] block() {
		return block;
	}

	public static double[] goal() {
		return goal;
	}

	public static Integer item() {
		return item;
	}
}
