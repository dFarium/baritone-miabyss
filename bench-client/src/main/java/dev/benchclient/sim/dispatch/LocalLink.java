package dev.benchclient.sim.dispatch;

import com.google.gson.JsonObject;
import dev.benchclient.core.Link;
import dev.benchclient.core.Uplink;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * El enlace del worker sin red: `AssignedWork` habla con él como con `Link`. Cada mensaje llega `delayMs` después y la
 * respuesta tarda otro tanto. No simula cortes ni reintentos.
 */
public final class LocalLink implements Uplink {
	private record Out(long at, long seq, String type, JsonObject body, Long assignment, Integer generation) {}

	private record In(long at, Link.Event event, Long confirms) {}

	private final LocalHub hub;
	private final long worker;
	private final LongSupplier clock;
	private final long delayMs;
	private final ArrayDeque<Out> out = new ArrayDeque<>();
	private final ArrayDeque<In> in = new ArrayDeque<>();
	private Long heldAssignment;
	private Integer heldGeneration;
	private Long confirmed;
	private long seq;
	private long nextHeartbeat;

	LocalLink(LocalHub hub, long worker, LongSupplier clock, long delayMs) {
		this.hub = hub;
		this.worker = worker;
		this.clock = clock;
		this.delayMs = delayMs;
		nextHeartbeat = clock.getAsLong();
	}

	@Override
	public void start() {
	}

	/** El reparto no decide nada con el estado del jugador: no viaja. */
	@Override
	public void status(JsonObject value) {
	}

	@Override
	public void close() {
		hub.disconnect(worker);
	}

	@Override
	public void send(String type, JsonObject body, Long assignment, Integer generation) {
		out.add(new Out(clock.getAsLong(), ++seq, type, body, assignment, generation));
	}

	@Override
	public void holding(Long assignment, Integer generation) {
		heldAssignment = assignment;
		heldGeneration = generation;
	}

	@Override
	public Long confirmedNanos() {
		return confirmed;
	}

	void deliver(Link.Event event, Long confirms) {
		in.add(new In(clock.getAsLong() + delayMs, event, confirms));
	}

	@Override
	public Link.Event poll() {
		while (!in.isEmpty() && in.peek().at() <= clock.getAsLong()) {
			In next = in.poll();
			if (next.confirms() != null) confirmed = next.confirms();
			if (next.event() != null) return next.event();
		}
		return null;
	}

	/** Manda el latido que toque y entrega al orquestador lo que ya llegó. Lo llama `LocalHub` cada tick. */
	void pump(long heartbeatMs) {
		long now = clock.getAsLong();
		if (now >= nextHeartbeat) {
			nextHeartbeat = now + heartbeatMs;
			out.add(new Out(now, ++seq, "Heartbeat", new JsonObject(), heldAssignment, heldGeneration));
		}
		while (!out.isEmpty() && out.peek().at() + delayMs <= now) {
			Out m = out.poll();
			Dispatcher.Reply reply = hub.receive(worker, m.seq(), m.type(), m.body(), m.assignment(), m.generation());
			// La hora confirmada es la de envío, en ns, como en `Link`.
			deliver(reply.ok() ? null : new Link.Event.Rejected(m.type(), m.assignment(), reply.reason()),
				reply.ok() ? (Long) (m.at() * 1_000_000) : null);
		}
	}

	/** La bienvenida y los avisos, con la forma de `Link.Event`. */
	void notice(Dispatcher.Notice n) {
		deliver(n.type().equals("Welcome") ? new Link.Event.Welcome(n.body(), new HashSet<>(Set.of()))
			: new Link.Event.Message(n.type(), n.body(), n.assignment(), n.generation()), null);
	}
}
