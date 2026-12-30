package dev.benchclient.core;

/**
 * La traza del tick en curso (docs/19-traza.md): solo anota, nada del worker la consulta para decidir. Apagada, que es
 * como queda sin runner, cada apunte no hace nada.
 */
public final class Trace {
	public enum Do {
		MINA_PIEDRA, MINA_MINERAL, MINA_PAUSA,
		MUEVE_CARRIL, MUEVE_BAJA, MUEVE_SECTOR, MUEVE_DEPOSITO, MUEVE_CUARTO,
		OBJETO_CAMINO, OBJETO_ESPERA,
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

		/** Es uno de los `mina-*`. */
		public boolean mining() {
			return this == MINA_PIEDRA || this == MINA_MINERAL || this == MINA_PAUSA;
		}
	}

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

	/** Al final del tick, ya sabiendo si se camina: lo que se definía por estar parado pasa a ser camino. */
	public static void finish(boolean walking) {
		if (!on) return;
		walk = walking;
		if (!walking) return;
		if (state == Do.MINA_PAUSA) state = Do.MUEVE_CARRIL;
		else if (state == Do.REPASO_MIRA) state = Do.REPASO_CAMINO;
	}

	public static Do current() {
		return state;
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
