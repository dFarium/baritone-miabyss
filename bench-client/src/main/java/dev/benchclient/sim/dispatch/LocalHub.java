package dev.benchclient.sim.dispatch;

import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Lo que hacen `WorkerHub` y `Sweeper`: reparte tras cada mensaje y revisa los plazos cada 500 ms. Se llama a
 * {@link #tick} en cada tick, antes de que los workers hagan el suyo.
 */
public final class LocalHub {
	private static final long SWEEP_MS = 500;

	private final Dispatcher dispatcher;
	private final Dispatcher.Options options;
	private final LongSupplier clock;
	private final Map<Long, LocalLink> links = new LinkedHashMap<>();
	private long nextSweep;

	public LocalHub(Dispatcher dispatcher, Dispatcher.Options options, LongSupplier clock) {
		this.dispatcher = dispatcher;
		this.options = options;
		this.clock = clock;
	}

	public LocalLink connect(long worker, long delayMs) {
		LocalLink link = new LocalLink(this, worker, clock, delayMs);
		links.put(worker, link);
		send(dispatcher.register(worker));
		return link;
	}

	public void disconnect(long worker) {
		links.remove(worker);
	}

	/** Para pausar, reanudar, detener o reactivar: lo que devuelva el `Dispatcher` se entrega con esto. */
	public void send(List<Dispatcher.Notice> notices) {
		for (Dispatcher.Notice n : notices) {
			LocalLink link = links.get(n.worker());
			if (link != null) link.notice(n);
		}
	}

	Dispatcher.Reply receive(long worker, long seq, String type, JsonObject body, Long assignment, Integer generation) {
		Dispatcher.Reply reply = dispatcher.handle(worker, worker + "-" + seq, seq, type, body, assignment, generation);
		send(reply.notices());
		send(dispatcher.dispatch(links.keySet()));
		return reply;
	}

	public void tick() {
		links.values().forEach(l -> l.pump(options.heartbeat()));
		if (clock.getAsLong() >= nextSweep) {
			nextSweep = clock.getAsLong() + SWEEP_MS;
			dispatcher.sweep();
			send(dispatcher.dispatch(links.keySet()));
			send(dispatcher.commandsToResend(links.keySet()));
		}
	}
}
