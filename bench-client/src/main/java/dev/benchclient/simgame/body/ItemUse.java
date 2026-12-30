package dev.benchclient.simgame.body;

/**
 * Comer y beber: lo que ve el cliente desde que pulsa usar hasta que el servidor lo confirma. El cliente nunca consume
 * por su cuenta: el objeto, la comida y el efecto cambian cuando llega la confirmación, `useTicks + rtt` después.
 */
public final class ItemUse {
	/** Con esta fracción de las teclas se camina mientras se usa, y no se puede correr. */
	public static final float SPEED = 0.2F;

	public enum Event { NONE, COMPLETED, CANCELLED }

	private final int rtt;
	private boolean using;
	private int slot;
	private int useTicks;
	private long started;
	/** Tick en que el cliente soltó, o −1. */
	private long released = -1;

	public ItemUse(int rtt) {
		this.rtt = rtt;
	}

	/** `useTicks` es `Consumable.consumeTicks()`: 32 para pan y pociones. No hace nada si ya se está usando algo. */
	public boolean start(long tick, int slot, int useTicks) {
		if (using) return false;
		using = true;
		this.slot = slot;
		this.useTicks = useTicks;
		started = tick;
		released = -1;
		return true;
	}

	/** Se soltó la tecla. */
	public void release(long tick) {
		if (using && released < 0) released = tick;
	}

	/** Cambió la casilla de la mano: el servidor deja de usar. */
	public void select(long tick, int selected) {
		if (selected != slot) release(tick);
	}

	/** Si el cliente sigue usando: mientras, va frenado. */
	public boolean using() {
		return using && released < 0;
	}

	public int slot() {
		return slot;
	}

	/**
	 * Una vez por tick. `COMPLETED` es el momento de gastar el objeto y aplicar su efecto. Como el uso y el soltar tardan
	 * lo mismo en llegar, solo se completa si se aguantó `useTicks`.
	 */
	public Event tick(long tick) {
		if (!using) return Event.NONE;
		if (released >= 0 && released - started < useTicks) {
			using = false;
			return Event.CANCELLED;
		}
		if (tick - started < useTicks + rtt) return Event.NONE;
		using = false;
		return Event.COMPLETED;
	}
}
