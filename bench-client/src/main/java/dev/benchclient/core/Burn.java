package dev.benchclient.core;

import java.util.ArrayDeque;
import java.util.List;

/**
 * Tirar la piedra sobrante a la lava, un tick por llamada (docs/08-deposito.md). Como en `Transfer`, el servidor no
 * confirma cada clic: se espera y se mira qué sigue en el inventario.
 */
public final class Burn {
	public interface Station {
		/** El jugador ya está parado y se puede calcular el tiro. */
		boolean still();

		/** Comprueba la lava y que un objeto cae en ella desde donde está el jugador; si es así, mira hacia allí. */
		boolean aim();

		/** La mirada, la posición y la lava siguen como cuando se apuntó. */
		boolean steady();

		/** Casillas del inventario con montones que sobran. */
		List<Integer> surplus();

		/** La casilla contiene piedra de la que se tira. */
		boolean stone(int slot);

		/** Toda la piedra que hay en el inventario. */
		int stoneCount();

		/** Tira el montón entero de la casilla. */
		void toss(int slot);
	}

	/** Para que el giro salga en el paquete de movimiento antes del primer clic. */
	static final int SETTLE_TICKS = 2;
	/** Veces que se vuelve a apuntar antes de dar la estación por inservible. */
	static final int MAX_AIMS = 20;
	/** Ticks que se espera a que el jugador se quede quieto. */
	static final int STILL_LIMIT = 100;

	private enum Phase { AIM, SETTLE, TOSS, CONFIRM }

	private final Station station;
	private final ArrayDeque<Integer> pending = new ArrayDeque<>();
	private Phase phase = Phase.AIM;
	private int ticks;
	private int rounds;
	private int aims;
	/** La piedra que había antes del primer tiro, o -1. */
	private int before = -1;
	private int burned;
	private boolean unavailable;

	public Burn(Station station) {
		this.station = station;
	}

	/** Piedra que el servidor ya no tiene en el inventario. */
	public int burned() {
		return burned;
	}

	/** Terminó sin poder usar la estación. */
	public boolean unavailable() {
		return unavailable;
	}

	/** Devuelve true cuando no sobra nada o la estación no sirve. */
	public boolean tick() {
		ticks++;
		if ((phase == Phase.SETTLE || phase == Phase.TOSS) && !station.steady()) to(Phase.AIM);
		switch (phase) {
			case AIM -> {
				if (!station.still() && ticks <= STILL_LIMIT) return false;
				if (++aims > MAX_AIMS || !station.aim()) {
					unavailable = true;
					return true;
				}
				if (before < 0) before = station.stoneCount();
				to(Phase.SETTLE);
			}
			case SETTLE -> {
				if (ticks < SETTLE_TICKS) return false;
				pending.clear();
				pending.addAll(station.surplus());
				to(Phase.TOSS);
				// Ya esperó: el primero sale en el tick siguiente.
				ticks = Transfer.CLICK_TICKS - 1;
			}
			case TOSS -> {
				if (ticks < Transfer.CLICK_TICKS) return false;
				Integer slot = pending.poll();
				// Justo antes del clic: jamás otra cosa que piedra.
				if (slot != null && station.stone(slot)) station.toss(slot);
				to(pending.isEmpty() ? Phase.CONFIRM : Phase.TOSS);
			}
			case CONFIRM -> {
				if (ticks < Transfer.CONFIRM_TICKS) return false;
				burned = Math.max(0, before - station.stoneCount());
				int left = station.surplus().size();
				if (left == 0) return true;
				if (++rounds >= Transfer.ROUNDS) {
					throw new IllegalStateException("Quedan " + left + " montones sin tirar tras " + Transfer.ROUNDS + " intentos");
				}
				to(Phase.AIM);
			}
		}
		return false;
	}

	private void to(Phase next) {
		phase = next;
		ticks = 0;
	}
}
