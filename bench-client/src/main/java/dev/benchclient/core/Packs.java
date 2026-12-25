package dev.benchclient.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Guardar en las mochilas o sacar de ellas, un tick por llamada (docs/17-mochilas.md). Recorre las mochilas una vez: de
 * cada una, como `Transfer`, hace los clics, cierra, vuelve a abrir y mira qué quedó según el servidor. Nunca lanza:
 * la mochila que falla se aparta y el motivo queda en `failure`.
 */
public final class Packs {
	public interface Box {
		/** Casilla del inventario con la siguiente mochila que usar, sin contar las de `done`, o −1. */
		int next(Set<Integer> done);

		/** Clic derecho sobre la mochila, sin ninguna otra ventana abierta; devuelve false si no se pudo. */
		boolean open(int pack);

		/** Llegó la ventana de la mochila y el cursor está vacío. */
		boolean isOpen();

		/** Devuelve a su casilla la caja que quedó en el cursor; false si no había nada que devolver. */
		boolean putBack(int pack);

		/** Con la ventana abierta, casillas de origen que aún tienen algo: del inventario al guardar, de la mochila al sacar. */
		List<Integer> source();

		/** Las de `source` que se pueden pasar ahora, en el orden de los clics. */
		List<Integer> movable(List<Integer> source);

		void click(int slot);

		void close();

		/** Esa mochila no se usa más hasta el próximo viaje. */
		void failed(int pack, String why);
	}

	/** Un montón para calcular si cabe; `key` iguala a los que se apilan entre sí. */
	public record Load(int key, int count, int max) {}

	public static final int SLOTS = 27;

	private enum Phase { PICK, OPEN, WAIT, CLICK, CONFIRM, RESTORE }

	private final Box box;
	private final Set<Integer> done = new HashSet<>();
	private final ArrayDeque<Integer> pending = new ArrayDeque<>();
	private Phase phase = Phase.PICK;
	private int ticks;
	private int pack;
	/** Rondas seguidas sin que se moviera nada. */
	private int rounds;
	/** Montones que había en el origen al planificar la última ronda. */
	private int planned;
	private int moved;
	private String failure;

	public Packs(Box box) {
		this.box = box;
	}

	/** Montones que el servidor ya confirmó fuera del origen. */
	public int moved() {
		return moved;
	}

	/** El último fallo, o null. */
	public String failure() {
		return failure;
	}

	/** Devuelve true cuando no queda mochila que usar, con la ventana ya cerrada. */
	public boolean tick() {
		ticks++;
		// La ventana se cerró sola: se vuelve a abrir y se mira qué quedó.
		if ((phase == Phase.CLICK || phase == Phase.CONFIRM) && !box.isOpen()) to(Phase.OPEN);
		switch (phase) {
			case PICK -> {
				pack = box.next(done);
				if (pack < 0) return true;
				rounds = 0;
				planned = 0;
				to(Phase.OPEN);
			}
			case OPEN -> {
				if (ticks < Transfer.CLICK_TICKS) return false;
				if (!box.open(pack)) fail("no se pudo abrir");
				else to(Phase.WAIT);
			}
			case WAIT -> {
				if (!box.isOpen()) {
					if (ticks <= Transfer.OPEN_LIMIT) return false;
					// Sin ventana, el clic derecho pudo ser uno normal y la caja estar en el cursor.
					if (box.putBack(pack)) to(Phase.RESTORE);
					else fail("la ventana no se abrió");
					return false;
				}
				if (ticks >= Transfer.CONTENT_TICKS) plan();
			}
			case CLICK -> {
				if (ticks < Transfer.CLICK_TICKS) return false;
				box.click(pending.poll());
				to(pending.isEmpty() ? Phase.CONFIRM : Phase.CLICK);
			}
			case CONFIRM -> {
				if (ticks < Transfer.CONFIRM_TICKS) return false;
				box.close();
				to(Phase.OPEN);
			}
			case RESTORE -> {
				if (ticks >= Transfer.CONFIRM_TICKS) fail("la ventana no se abrió");
			}
		}
		return false;
	}

	/** Con la mochila recién abierta: cuenta lo que ya salió y prepara los clics que faltan. */
	private void plan() {
		List<Integer> source = box.source();
		if (source.size() < planned) {
			moved += planned - source.size();
			rounds = 0;
		}
		planned = source.size();
		List<Integer> movable = box.movable(source);
		if (movable.isEmpty()) {
			leave();
		} else if (++rounds > Transfer.ROUNDS) {
			fail("el servidor no confirma los clics");
		} else {
			pending.clear();
			pending.addAll(movable);
			to(Phase.CLICK);
		}
	}

	private void fail(String why) {
		failure = why;
		box.failed(pack, why);
		leave();
	}

	private void leave() {
		box.close();
		done.add(pack);
		to(Phase.PICK);
	}

	private void to(Phase next) {
		phase = next;
		ticks = 0;
	}

	/** Cabe en esa mochila, aunque sea en parte. */
	public static boolean hasRoom(List<Load> pack, Load stack) {
		return pack.size() < SLOTS || pack.stream().anyMatch(held -> held.key() == stack.key() && held.count() < held.max());
	}

	/** Todos los montones caben enteros, llenando las mochilas en orden como lo hace el juego. */
	public static boolean fitsAll(List<Load> loose, List<List<Load>> packs) {
		List<Load> left = new ArrayList<>(loose);
		for (List<Load> content : packs) {
			List<Load> held = new ArrayList<>(content);
			for (int i = 0; i < left.size(); i++) {
				Load stack = left.get(i);
				int count = stack.count();
				for (int slot = 0; slot < held.size() && count > 0; slot++) {
					Load other = held.get(slot);
					if (other.key() != stack.key() || other.count() >= other.max()) continue;
					int put = Math.min(count, other.max() - other.count());
					held.set(slot, new Load(other.key(), other.count() + put, other.max()));
					count -= put;
				}
				if (count > 0 && held.size() < SLOTS) {
					held.add(new Load(stack.key(), count, stack.max()));
					count = 0;
				}
				left.set(i, new Load(stack.key(), count, stack.max()));
			}
			left.removeIf(stack -> stack.count() == 0);
		}
		return left.isEmpty();
	}
}
