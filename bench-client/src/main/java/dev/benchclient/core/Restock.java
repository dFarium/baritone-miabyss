package dev.benchclient.core;

/**
 * La visita a un cofre `potions` o `food`, un tick por llamada: un clic por montón hasta completar. Como en
 * `PickSwap`, vale lo que el servidor mande al reabrir. Nunca lanza: ante cualquier fallo cierra la ventana y deja el
 * motivo en `failure`.
 */
public final class Restock {
	public interface Box {
		/** Pide abrirlo; devuelve false si no está o no se alcanza. */
		boolean open();

		boolean isOpen();

		/** Unidades que hay en el inventario. */
		int held();

		/** Una casilla del cofre abierto con algo que sirva y quepa, o −1. */
		int find();

		/** Pasa al inventario el montón de esa casilla. */
		void take(int slot);

		void close();
	}

	/** Clics sin efecto que se toleran: otro pudo llevarse ese montón primero. */
	private static final int RETRIES = 2;

	private enum Phase { OPEN, WAIT, CLICK, CONFIRM }

	private final Box box;
	private final int target;
	private Phase phase = Phase.OPEN;
	private int ticks;
	/** Lo que había antes del primer clic y antes del último; −1 sin empezar. */
	private int initial = -1;
	private int before = -1;
	private int from;
	private int taken;
	private int missed;
	private String failure;

	public Restock(Box box, int target) {
		this.box = box;
		this.target = target;
	}

	/** Unidades que el servidor ya confirmó. */
	public int taken() {
		return taken;
	}

	/** Por qué se abandonó la visita, o null. */
	public String failure() {
		return failure;
	}

	/** Devuelve true al terminar, bien o mal, con la ventana ya cerrada. */
	public boolean tick() {
		ticks++;
		if (phase != Phase.OPEN && phase != Phase.WAIT && !box.isOpen()) return fail("la ventana se cerró sola");
		switch (phase) {
			case OPEN -> {
				if (!box.open()) return fail("el cofre no está o no se alcanza");
				to(Phase.WAIT);
			}
			case WAIT -> {
				if (!box.isOpen()) return ticks > Transfer.OPEN_LIMIT && fail("la ventana no se abrió");
				if (ticks < Transfer.CONTENT_TICKS) return false;
				return plan();
			}
			case CLICK -> {
				if (ticks < Transfer.CLICK_TICKS) return false;
				box.take(from);
				to(Phase.CONFIRM);
			}
			case CONFIRM -> {
				if (ticks < Transfer.CONFIRM_TICKS) return false;
				box.close();
				to(Phase.OPEN);
			}
		}
		return false;
	}

	/** Con el cofre recién abierto: comprueba el clic anterior y prepara el siguiente. */
	private boolean plan() {
		int held = box.held();
		if (before >= 0) {
			if (held <= before && ++missed > RETRIES) return fail("el servidor no confirmó el clic");
			taken = held - initial;
		} else {
			initial = held;
		}
		from = held < target ? box.find() : -1;
		if (from < 0) {
			box.close();
			return true;
		}
		before = held;
		to(Phase.CLICK);
		return false;
	}

	private boolean fail(String reason) {
		failure = reason;
		box.close();
		return true;
	}

	private void to(Phase next) {
		phase = next;
		ticks = 0;
	}
}
