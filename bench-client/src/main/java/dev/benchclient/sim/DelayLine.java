package dev.benchclient.sim;

import java.util.ArrayDeque;
import java.util.function.Consumer;

/** Un viaje de duración fija en ticks, para lo que se envía o se recibe: llega en el mismo orden en que salió. */
public final class DelayLine<T> {
	private record Sent<T>(long due, T value) {}

	private final int delay;
	private final ArrayDeque<Sent<T>> queue = new ArrayDeque<>();

	public DelayLine(int delay) {
		this.delay = delay;
	}

	public void send(long tick, T value) {
		queue.add(new Sent<>(tick + delay, value));
	}

	/** Entrega lo que ya llegó en ese tick. */
	public void deliver(long tick, Consumer<T> into) {
		while (!queue.isEmpty() && queue.peek().due <= tick) into.accept(queue.poll().value);
	}
}
