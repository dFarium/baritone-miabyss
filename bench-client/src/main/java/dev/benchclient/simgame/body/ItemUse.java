package dev.benchclient.simgame.body;

/**
 * Comer y beber en el servidor: cuenta los ticks desde que le llega el uso, el de llegada incluido. El cliente se entera
 * un viaje de ida y vuelta después de `useTicks`; los retrasos los pone quien la usa.
 */
public final class ItemUse {
	/** Con esta fracción de las teclas se camina mientras se usa, y no se puede correr. */
	public static final float SPEED = 0.2F;

	private int slot;
	/** Ticks que faltan; 0 sin usar nada. */
	private int left;

	/** `useTicks` es `Consumable.consumeTicks()`: 32 para pan y pociones. No hace nada si ya se está usando algo. */
	public boolean start(int slot, int useTicks) {
		if (left > 0) return false;
		this.slot = slot;
		left = useTicks;
		return true;
	}

	/** Llegó que se soltó la tecla o que cambió la casilla de la mano. */
	public void release() {
		left = 0;
	}

	public boolean using() {
		return left > 0;
	}

	public int slot() {
		return slot;
	}

	/** Una vez por tick: true en el que se completa, que es cuando se gasta el objeto. */
	public boolean tick() {
		return left > 0 && --left == 0;
	}
}
