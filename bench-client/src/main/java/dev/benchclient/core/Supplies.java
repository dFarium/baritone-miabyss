package dev.benchclient.core;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;

/** Las reglas de pociones y comida (docs/15-pociones-y-comida.md). Los números son provisionales y están solo aquí. */
public final class Supplies {
	/** Con este nivel de prisa minera o más, la poción sirve y el efecto cuenta. */
	public static final int HASTE_LEVEL = 2;
	/** Se bebe cuando al efecto le quedan estos ticks o menos: 2,5 s, y beber tarda menos de 2. */
	public static final int DRINK_AT = 50;
	/** Con menos bloques que estos en el sector, la poción se gastaría andando. */
	public static final int MIN_BLOCKS = 150;
	/** Pociones que se llevan encima. */
	public static final int POTIONS = 3;
	/** Con mochilas hay un viaje por piso, y a cada worker le tocan unos 8 sectores (docs/17). */
	public static final int POTIONS_WITH_PACKS = 8;
	/** Con menos comida que esta se completa hasta `FOOD`. */
	public static final int FOOD_LOW = 16;
	public static final int FOOD = 32;
	/** Se come con este hambre o menos; con la vida incompleta, desde `EAT_HURT`, que es cuando regenera. */
	public static final int EAT = 14;
	public static final int EAT_HURT = 17;
	/** Con este hambre o menos y nada que comer se espera al operador. */
	public static final int STARVING = 3;
	/** Tras un fallo no se reintenta hasta pasados 30 s. */
	public static final int RETRY_TICKS = 600;
	/** Tope de beber o comer. */
	public static final int TIMEOUT_TICKS = 100;
	/** El identificador de Geary de la poción del servidor. */
	public static final String PREFAB = "mineinabyss:haste_potion_upgraded";
	private static final String PREFABS_KEY = "geary:prefabs";

	public enum Kind { POTION, FOOD }

	/** Qué está haciendo el worker cuando podría consumir algo. */
	public enum Situation {
		MINING,
		/** Repasando: solo mira y recoge. */
		REVIEW,
		/** Quieto, esperando algo. */
		IDLE,
		/** En un trayecto o en el depósito. */
		MOVING
	}

	/** `hasteTicks` es 0 sin prisa de nivel suficiente. `blocksLeft` solo se consulta si hace falta. */
	public record Status(Situation situation, int hasteTicks, IntSupplier blocksLeft, boolean tripPending, int food, boolean hurt) {}

	private Supplies() {}

	public static boolean wantsPotion(Status s) {
		return s.situation == Situation.MINING && !s.tripPending && s.hasteTicks <= DRINK_AT && s.blocksLeft.getAsInt() >= MIN_BLOCKS;
	}

	public static boolean wantsFood(Status s) {
		return s.situation != Situation.MOVING && (s.food <= EAT || s.food <= EAT_HURT && s.hurt);
	}

	public static boolean starving(Status s) {
		return s.situation != Situation.MOVING && !s.tripPending && s.food <= STARVING;
	}

	/** Hasta cuántas unidades se completa en este viaje; 0 si con las que hay no toca pasar por los cofres. */
	public static int target(Kind kind, int held, boolean packs) {
		int potions = packs ? POTIONS_WITH_PACKS : POTIONS;
		if (kind == Kind.POTION) return held < potions ? potions : 0;
		return held < FOOD_LOW ? FOOD : 0;
	}

	/** Un aviso hasta que la causa desaparezca. */
	public static final class Once {
		private boolean said;

		/** True la primera vez que `missing` es cierto desde la última vez que no lo fue. */
		public boolean report(boolean missing) {
			boolean first = missing && !said;
			said = missing;
			return first;
		}
	}

	/**
	 * Los datos propios del objeto (mapas, listas, textos y bytes, como el NBT) llevan en `geary:prefabs`, a cualquier
	 * profundidad, alguno de esos identificadores. Geary puede guardarlo como texto o codificado en CBOR.
	 */
	public static boolean prefab(Object data, Set<String> ids) {
		if (data instanceof Map<?, ?> map) {
			return map.entrySet().stream().anyMatch(e -> PREFABS_KEY.equals(e.getKey()) ? names(e.getValue(), ids) : prefab(e.getValue(), ids));
		}
		return data instanceof List<?> list && list.stream().anyMatch(item -> prefab(item, ids));
	}

	private static boolean names(Object value, Set<String> ids) {
		if (value instanceof String text) return ids.contains(text);
		if (value instanceof List<?> list) return list.stream().anyMatch(item -> names(item, ids));
		return value instanceof byte[] bytes && ids.stream().anyMatch(id -> encoded(bytes, id));
	}

	/** El texto entero, o una cadena CBOR con su longitud delante: así un identificador no vale como prefijo de otro. */
	private static boolean encoded(byte[] bytes, String id) {
		byte[] name = id.getBytes(StandardCharsets.UTF_8);
		if (Arrays.equals(bytes, name)) return true;
		if (name.length > 255) return false;
		byte[] head = name.length < 24 ? new byte[] {(byte) (0x60 + name.length)} : new byte[] {0x78, (byte) name.length};
		for (int from = 0; from + head.length + name.length <= bytes.length; from++) {
			int start = from + head.length;
			if (Arrays.equals(bytes, from, start, head, 0, head.length) && Arrays.equals(bytes, start, start + name.length, name, 0, name.length)) return true;
		}
		return false;
	}
}
