package dev.benchclient.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Las reglas de amenaza, retirada y vuelta (docs/16-seguridad.md). Los números son provisionales y están solo aquí.
 * Los tiempos van en ticks (20 por segundo).
 */
public final class Threats {
	/** A esta distancia o menos, solo si está a la vista. */
	public static final double SIGHT = 12;
	/** A esta distancia o menos, aunque no se vea. */
	public static final double NEAR = 5;
	/** Con esta vida o menos se retira; no vuelve hasta tener `HEALTHY`. */
	public static final double LOW_HEALTH = 8;
	public static final double HEALTHY = 16;
	public static final int CALM_TICKS = 600;
	public static final int MAX_CALM_TICKS = 6000;
	/** Retirarse otra vez antes de este tiempo de trabajo dobla la espera. */
	public static final int RELAPSE_TICKS = 2400;
	/** Con la amenaza más de esto, se avisa una vez. */
	public static final int PERSISTS_TICKS = 6000;
	/** Las piezas de un mismo mob sin soporte común se agrupan si están a menos de esto. */
	private static final double SAME_MOB = 3;
	private static final String NAMESPACE = "modelengine:";

	/**
	 * Modelos de los mobs sin ataque de `MineInAbyss/server-config` (commit f27f5e37076132494fd5ece9224593b355ed75ca,
	 * carpeta `servers_shared/survwild/plugins/MythicMobs/packs`): sin metas de ataque, sin daño y sin habilidades que
	 * dañen o cieguen al jugador. Lo que no está aquí es peligroso, incluido lo desconocido.
	 */
	public static final Set<String> HARMLESS = Set.of(
		"praying_skeleton_1", "praying_skeleton_2", "praying_skeleton_3", "praying_skeleton_4", "praying_skeleton_5",
		"golden_skeleton_1", "golden_skeleton_2", "charred_skeleton_1", "charred_skeleton_2",
		"dead_delver_blackw_01", "dead_delver_blackw_02", "dead_delver_blackw_03",
		"dead_delver_bluew_01", "dead_delver_bluew_02", "dead_delver_bluew_03",
		"dead_delver_moonw_01", "dead_delver_moonw_02", "dead_delver_moonw_03",
		"dead_delver_redw_01", "dead_delver_redw_02", "dead_delver_redw_03",
		"abyssal_snail", "amakagame", "ashimite", "billabonk", "fuwagi", "ikonia", "kakatsumuri", "neritantan", "okibo",
		"rinsipede", "sakuranbo", "shroombear", "amanojaku", "hamashirama", "ikenosuke", "makihige", "tenkoume", "hashofu",
		"rohana");

	private Threats() {}

	/** El mob de un modelo `modelengine:<mob>/<parte>`; vacío si el modelo es otra cosa. */
	public static Optional<String> mob(String model) {
		if (model == null || !model.startsWith(NAMESPACE)) return Optional.empty();
		int slash = model.indexOf('/');
		String name = model.substring(NAMESPACE.length(), slash < 0 ? model.length() : slash);
		return name.isEmpty() ? Optional.empty() : Optional.of(name);
	}

	public static boolean dangerous(String mob) {
		return !HARMLESS.contains(mob);
	}

	/** Una pieza de un mob. `carrier` es el id de la entidad que la lleva, o −1. */
	public record Piece(String mob, int carrier, double x, double y, double z, double distance, boolean visible) {}

	/** Un mob entero: su pieza más cercana y si se ve alguna. */
	public record Sighting(String mob, double distance, boolean visible) {
		public boolean threatens() {
			return distance <= NEAR || visible && distance <= SIGHT;
		}
	}

	public static List<Sighting> group(List<Piece> pieces) {
		List<List<Piece>> groups = new ArrayList<>();
		for (Piece piece : pieces) {
			List<Piece> own = groups.stream().filter(g -> g.stream().anyMatch(other -> sameMob(piece, other))).findFirst().orElse(null);
			if (own == null) groups.add(own = new ArrayList<>());
			own.add(piece);
		}
		return groups.stream().map(g -> new Sighting(g.getFirst().mob, g.stream().mapToDouble(Piece::distance).min().orElseThrow(),
			g.stream().anyMatch(Piece::visible))).toList();
	}

	private static boolean sameMob(Piece a, Piece b) {
		if (!a.mob.equals(b.mob)) return false;
		if (a.carrier >= 0 && b.carrier >= 0) return a.carrier == b.carrier;
		return Math.hypot(Math.hypot(a.x - b.x, a.y - b.y), a.z - b.z) < SAME_MOB;
	}

	/** El reloj de la retirada: cuándo irse y cuándo volver. Se llama una vez por tick. */
	public static final class Alarm {
		private boolean active;
		private boolean before;
		private int wait = CALM_TICKS;
		private int calm;
		private int worked;
		private int lasted;
		private boolean warned;

		/** `working`: este tick se excavó sin retirada. Devuelve true si hay que avisar de que la retirada se alarga. */
		public boolean tick(boolean threat, double health, boolean working) {
			boolean danger = threat || health <= LOW_HEALTH;
			if (!active) {
				if (working) worked++;
				if (!danger) return false;
				wait = before && worked < RELAPSE_TICKS ? Math.min(wait * 2, MAX_CALM_TICKS) : CALM_TICKS;
				active = true;
				before = true;
				calm = 0;
				lasted = 0;
				warned = false;
			}
			lasted++;
			calm = threat ? 0 : calm + 1;
			if (!threat && calm >= wait && health >= HEALTHY) {
				active = false;
				worked = 0;
				return false;
			}
			if (warned || lasted <= PERSISTS_TICKS) return false;
			warned = true;
			return true;
		}

		public boolean active() {
			return active;
		}

		/** Los ticks de calma que se piden en esta retirada. */
		public int calmNeeded() {
			return wait;
		}

		/** Tras morir no queda nada que esperar. */
		public void reset() {
			active = false;
			before = false;
			wait = CALM_TICKS;
		}
	}
}
