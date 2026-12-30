package dev.benchclient.simgame.body;

import java.util.ArrayDeque;
import java.util.function.Consumer;

/**
 * Lo que el cliente ya pintó y el servidor aún no contestó. La respuesta llega `rtt` ticks después: entonces manda lo
 * que diga el servidor, y lo que no coincida se deshace (bloque y montón).
 */
public final class Predictions<T> {
	private record Pending<T>(long due, T what) {
	}

	private final int rtt;
	private final ArrayDeque<Pending<T>> pending = new ArrayDeque<>();

	public Predictions(int rtt) {
		this.rtt = rtt;
	}

	public void add(long tick, T what) {
		pending.add(new Pending<>(tick + rtt, what));
	}

	/** Entrega, en orden, las que ya tienen respuesta. */
	public void answer(long tick, Consumer<T> reconcile) {
		while (!pending.isEmpty() && pending.peek().due <= tick) reconcile.accept(pending.poll().what);
	}

	public boolean empty() {
		return pending.isEmpty();
	}
}
