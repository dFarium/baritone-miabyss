package dev.benchclient.sim;

/**
 * Picar un bloque en supervivencia (docs/22, «Minado»). Como el juego, suma el avance de cada tick con lo que valga en
 * ese momento; como mucho una rotura por tick, y tras romper uno en varios ticks espera 5 antes de seguir con otro.
 */
public final class Mining {
	public static final int DELAY = 5;

	private float progress;
	private int delay;
	private boolean breaking;
	/** El tick de la última rotura, para no romper dos en el mismo. */
	private long brokeAt = Long.MIN_VALUE;

	/** La dureza del bloque; −1 si no se conoce. */
	public static float hardness(String state) {
		int open = state.indexOf('[');
		return switch (open < 0 ? state : state.substring(0, open)) {
			case "minecraft:stone" -> 1.5F;
			case "minecraft:cobblestone" -> 2.0F;
			case "minecraft:coal_ore", "minecraft:iron_ore" -> 3.0F;
			case "minecraft:chest", "minecraft:crafting_table" -> 2.5F;
			case "minecraft:oak_door" -> 3.0F;
			default -> -1;
		};
	}

	/**
	 * Avance por tick. `tool`: velocidad de la herramienta sobre ese bloque (1 la mano); `efficiency` y `haste`: niveles,
	 * 0 sin ellos; `harvests`: la herramienta vale para que suelte el bloque.
	 */
	public static float speed(float hardness, float tool, int efficiency, int haste, boolean harvests, boolean onGround) {
		float speed = tool;
		if (speed > 1.0F && efficiency > 0) speed += efficiency * efficiency + 1;
		if (haste > 0) speed *= 1.0F + haste * 0.2F;
		if (!onGround) speed /= 5.0F;
		return speed / hardness / (harvests ? 30 : 100);
	}

	/** Empieza otro bloque: lo avanzado se pierde. Con avance de 1 o más cae en el acto. */
	public boolean start(long tick, float perTick) {
		progress = 0;
		if (perTick >= 1) {
			if (brokeAt == tick) return false;
			brokeAt = tick;
			breaking = false;
			return true;
		}
		breaking = true;
		return false;
	}

	/** Un tick más con el botón pulsado; true si el bloque cae. */
	public boolean advance(long tick, float perTick) {
		if (delay > 0) {
			delay--;
			return false;
		}
		if (!breaking) return false;
		progress += perTick;
		if (progress < 1 || brokeAt == tick) return false;
		brokeAt = tick;
		breaking = false;
		progress = 0;
		delay = DELAY;
		return true;
	}

	/** El worker del mod anula la espera al romper, como si soltara y volviera a pulsar el botón. */
	public void release() {
		delay = 0;
	}

	public boolean breaking() {
		return breaking;
	}
}
