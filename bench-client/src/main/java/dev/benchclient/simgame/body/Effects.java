package dev.benchclient.simgame.body;

import java.util.Map;
import java.util.TreeMap;

/** Los efectos activos, por identificador (`minecraft:haste`). Un {@link #tick} por tick del servidor. */
public final class Effects {
	public static final String HASTE = "minecraft:haste";
	public static final String HUNGER = "minecraft:hunger";

	/** `amplifier` 1 es el nivel II. */
	public record Effect(int amplifier, int ticks) {
	}

	// TreeMap: el mismo orden en cada corrida.
	private final Map<String, Effect> active = new TreeMap<>();

	/**
	 * La regla del juego al beber: entra si es más fuerte, o igual y más larga. El juego además guarda debajo el efecto
	 * largo que queda tapado por uno más fuerte y corto; aquí no, porque el worker solo usa prisa de un nivel.
	 */
	public void apply(String id, int amplifier, int ticks) {
		Effect now = active.get(id);
		if (now == null || amplifier > now.amplifier || amplifier == now.amplifier && ticks > now.ticks) {
			active.put(id, new Effect(amplifier, ticks));
		}
	}

	/** La regla de la maldición del servidor: las duraciones se suman (docs/09). */
	public void extend(String id, int amplifier, int ticks) {
		Effect now = active.get(id);
		if (now == null) active.put(id, new Effect(amplifier, ticks));
		else active.put(id, new Effect(Math.max(amplifier, now.amplifier), now.ticks + ticks));
	}

	public Effect get(String id) {
		return active.get(id);
	}

	/** Nivel como lo pide `Mining`: 0 sin el efecto. */
	public int level(String id) {
		Effect effect = active.get(id);
		return effect == null ? 0 : effect.amplifier + 1;
	}

	public Map<String, Effect> all() {
		return java.util.Collections.unmodifiableMap(active);
	}

	public void clear() {
		active.clear();
	}

	public void tick() {
		active.replaceAll((id, e) -> new Effect(e.amplifier, e.ticks - 1));
		active.values().removeIf(e -> e.ticks <= 0);
	}
}
