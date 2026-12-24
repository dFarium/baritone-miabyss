package dev.benchclient.core;

import java.util.ArrayDeque;
import java.util.List;

/**
 * El traspaso a un cofre, un tick por llamada. El servidor no confirma cada clic: solo corrige lo que no le cuadra.
 * Por eso, tras los clics se cierra y se vuelve a abrir, y lo que siga en el inventario que manda el servidor se
 * intenta otra vez. Un montón cuenta como entregado cuando ya no está en esa lista.
 */
public final class Transfer {
	public interface Chest {
		/** Pide abrirlo; `isOpen` dice cuándo llegó la ventana. */
		void open();

		boolean isOpen();

		/** El inventario del jugador con la ventana abierta; `slot` es la casilla de esa ventana. */
		List<Deposit.Stack> inventory();

		/** Pasa al cofre el montón de la casilla. */
		void click(int slot);

		/** Queda sitio en el cofre para al menos una parte de ese montón. */
		boolean fits(int slot);

		void close();
	}

	/** Unos 7 clics por segundo: ritmo de persona. */
	static final int CLICK_TICKS = 3;
	/** El contenido llega justo detrás de la ventana. */
	static final int CONTENT_TICKS = 5;
	/** Más que un viaje de red: las correcciones de los clics ya habrán llegado. */
	static final int CONFIRM_TICKS = 20;
	static final int OPEN_LIMIT = 100;
	/** Veces que se intenta entregar antes de darse por vencido. */
	static final int ROUNDS = 3;

	private enum Phase { OPEN, WAIT, CLICK, CONFIRM }

	private final Chest chest;
	private final ArrayDeque<Integer> pending = new ArrayDeque<>();
	private Phase phase = Phase.OPEN;
	private int ticks;
	private int rounds;
	/** Montones pendientes al empezar la última ronda. */
	private int planned;
	private int delivered;
	private boolean full;

	public Transfer(Chest chest) {
		this.chest = chest;
	}

	/** Montones que el servidor ya no tiene en el inventario. */
	public int delivered() {
		return delivered;
	}

	/** Terminó porque lo que queda no cabe en este cofre. */
	public boolean full() {
		return full;
	}

	/** Devuelve true cuando no queda nada por entregar o nada de lo que queda cabe, con el cofre ya cerrado. */
	public boolean tick() {
		ticks++;
		if (phase != Phase.OPEN && phase != Phase.WAIT && !chest.isOpen()) {
			// La ventana se cerró sola: se vuelve a abrir y se mira qué quedó.
			to(Phase.OPEN);
		}
		switch (phase) {
			case OPEN -> {
				chest.open();
				to(Phase.WAIT);
			}
			case WAIT -> {
				if (!chest.isOpen()) {
					if (ticks > OPEN_LIMIT) throw new IllegalStateException("El cofre no se abrió en " + OPEN_LIMIT + " ticks");
					return false;
				}
				if (ticks < CONTENT_TICKS) return false;
				List<Integer> left = Deposit.toDeliver(chest.inventory());
				delivered += Math.max(0, planned - left.size());
				List<Integer> fitting = left.stream().filter(chest::fits).toList();
				if (fitting.isEmpty()) {
					// Sin sitio no es un fallo; que el servidor no confirme algo que sí cabe, sí.
					full = !left.isEmpty();
					chest.close();
					return true;
				}
				if (++rounds > ROUNDS) throw new IllegalStateException("Quedan " + left.size() + " montones sin entregar tras " + ROUNDS + " intentos");
				planned = left.size();
				pending.clear();
				pending.addAll(fitting);
				to(Phase.CLICK);
			}
			case CLICK -> {
				if (ticks < CLICK_TICKS) return false;
				chest.click(pending.poll());
				to(pending.isEmpty() ? Phase.CONFIRM : Phase.CLICK);
			}
			case CONFIRM -> {
				if (ticks < CONFIRM_TICKS) return false;
				chest.close();
				to(Phase.OPEN);
			}
		}
		return false;
	}

	private void to(Phase next) {
		phase = next;
		ticks = 0;
	}
}
