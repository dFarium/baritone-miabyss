package dev.benchclient.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * La conexión con el orquestador, en un hilo propio: registro, latidos, reintentos y reconexión. Nunca toca el
 * juego: lo recibido queda en una cola que el tick lee con `poll`.
 */
public final class Link implements AssignedWork.Port, AutoCloseable {
	/** Lo que el tick tiene que saber. */
	public sealed interface Event {
		/** `closed`: asignaciones que ya se entregaron o soltaron y aún estaban sin confirmar al llegar. */
		record Welcome(JsonObject body, Set<Long> closed) implements Event {}

		record Message(String type, JsonObject body, Long assignment, Integer generation) implements Event {}

		record Rejected(String type, Long assignment, String reason) implements Event {}

		/** No se reintenta. */
		record Fatal(String reason) implements Event {}
	}

	/** Esperas de la conexión, en milisegundos. */
	public record Timing(long connect, long silence, long firstRetry, long maxRetry) {
		/** El silencio tolerado supera los 7 s: antes de cortar, el worker ya paró y avisó por la misma conexión. */
		public static final Timing DEFAULT = new Timing(5_000, 9_000, 500, 5_000);
	}

	/** Para la grabación: cada mensaje, con true si sale. El token va en la cabecera y nunca pasa por aquí. */
	public static volatile java.util.function.BiConsumer<Boolean, JsonObject> tap;

	private static final int VERSION = 1;
	private static final long POLL_MILLIS = 50;

	private record Sent(long at, String type, Long assignment) {}

	private record Holding(long assignment, int generation) {}

	private record Closed(String reason) {}

	private final URI uri;
	private final String token;
	private final String clientVersion;
	private final Outbox outbox;
	private final LongSupplier clock;
	private final Timing timing;
	private final Consumer<String> log;
	private final ConcurrentLinkedQueue<Event> events = new ConcurrentLinkedQueue<>();
	private final Thread thread = new Thread(this::run, "orchestrator-link");
	private volatile boolean closed;
	private volatile boolean fatal;
	private volatile Holding holding;
	/** El cuerpo de `status` del latido, o null. Se sustituye entero: nunca se modifica uno ya entregado. */
	private volatile JsonObject status;
	private volatile Long confirmed;

	/** `server` es `127.0.0.1:puerto`; cualquier otra dirección se rechaza. El token no se registra nunca. */
	public Link(String server, String token, String clientVersion, Outbox outbox, LongSupplier clock, Timing timing,
			Consumer<String> log) {
		uri = URI.create("ws://" + server + "/ws/worker");
		if (!"127.0.0.1".equals(uri.getHost()) || uri.getUserInfo() != null || !"/ws/worker".equals(uri.getPath())) {
			throw new IllegalArgumentException("El orquestador solo puede estar en 127.0.0.1");
		}
		this.token = token;
		this.clientVersion = clientVersion;
		this.outbox = outbox;
		this.clock = clock;
		this.timing = timing;
		this.log = log;
	}

	public void start() {
		thread.setDaemon(true);
		thread.start();
	}

	public Event poll() {
		return events.poll();
	}

	@Override
	public void send(String type, JsonObject body, Long assignment, Integer generation) {
		outbox.add(envelope(type, body, assignment, generation));
	}

	@Override
	public void holding(Long assignment, Integer generation) {
		holding = assignment == null ? null : new Holding(assignment, generation);
	}

	/** Cómo está el jugador: va en los latidos siguientes. */
	public void status(JsonObject value) {
		status = value;
	}

	@Override
	public Long confirmedNanos() {
		return confirmed;
	}

	@Override
	public void close() {
		closed = true;
		thread.interrupt();
		try {
			thread.join(2_000);
		} catch (InterruptedException error) {
			Thread.currentThread().interrupt();
		}
		outbox.flush();
	}

	private void run() {
		long retry = timing.firstRetry;
		try (HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
				.connectTimeout(Duration.ofMillis(timing.connect)).build()) {
			while (!closed && !fatal) {
				try {
					if (session(http)) retry = timing.firstRetry;
				} catch (InterruptedException error) {
					break;
				} catch (Exception error) {
					log.accept("Sin conexión con el orquestador: " + error.getClass().getSimpleName());
				}
				if (closed || fatal) break;
				try {
					Thread.sleep(retry);
				} catch (InterruptedException error) {
					break;
				}
				retry = Math.min(retry * 2, timing.maxRetry);
			}
			// Sin esto, cerrar el cliente esperaría a que el otro extremo conteste.
			http.shutdownNow();
		}
	}

	/** Una conexión de principio a fin. Devuelve true si llegó a la bienvenida. */
	private boolean session(HttpClient http) throws Exception {
		BlockingQueue<Object> received = new LinkedBlockingQueue<>();
		WebSocket socket = http.newWebSocketBuilder().header("Authorization", "Bearer " + token)
			.connectTimeout(Duration.ofMillis(timing.connect))
			.buildAsync(uri, new Listener(received))
			.get(timing.connect, TimeUnit.MILLISECONDS);
		boolean welcomed = false;
		try {
			long[] seq = {0};
			Map<String, Sent> waiting = new LinkedHashMap<>();
			JsonObject registration = new JsonObject();
			registration.addProperty("clientVersion", clientVersion);
			transmit(socket, envelope("WorkerRegistered", registration, null, null), seq, waiting);
			long heartbeat = TimeUnit.SECONDS.toNanos(2);
			Long beat = null;
			while (!closed) {
				for (Object item = received.poll(POLL_MILLIS, TimeUnit.MILLISECONDS); item != null; item = received.poll()) {
					if (item instanceof Closed end) {
						if (end.reason.equals("invalid_credential") || end.reason.equals("unsupported_version")) fail(end.reason);
						else log.accept("El orquestador cerró la conexión: " + end.reason);
						return welcomed;
					}
					JsonObject message = JsonParser.parseString((String) item).getAsJsonObject();
					var listener = tap;
					if (listener != null) listener.accept(false, message);
					if (message.get("v").getAsInt() != VERSION) {
						fail("unsupported_version");
						return welcomed;
					}
					String type = message.get("type").getAsString();
					JsonObject body = message.getAsJsonObject("body");
					switch (type) {
						case "Ack" -> acknowledged(body, waiting);
						case "Welcome" -> {
							// La bienvenida confirma el registro.
							Sent register = waiting.values().iterator().next();
							waiting.clear();
							confirm(register.at);
							heartbeat = (long) (body.getAsJsonObject("timings").get("heartbeatSeconds").getAsDouble() * 1e9);
							events.add(new Event.Welcome(body, delivered()));
							welcomed = true;
						}
						default -> events.add(new Event.Message(type, body, number(message, "assignment"),
							message.has("generation") ? message.get("generation").getAsInt() : null));
					}
				}
				long now = clock.getAsLong();
				if (welcomed) {
					// Primero lo pendiente y después el latido: hasta el primero no llega trabajo nuevo.
					for (JsonObject pending : outbox.pending()) {
						if (!waiting.containsKey(pending.get("id").getAsString())) transmit(socket, pending, seq, waiting);
					}
					if (beat == null || now - beat >= heartbeat) {
						beat = now;
						Holding held = holding;
						JsonObject beatBody = new JsonObject();
						JsonObject vitals = status;
						if (vitals != null) beatBody.add("status", vitals);
						transmit(socket, envelope("Heartbeat", beatBody, held == null ? null : held.assignment,
							held == null ? null : held.generation), seq, waiting);
					}
				}
				outbox.flush();
				Iterator<Sent> oldest = waiting.values().iterator();
				if (oldest.hasNext() && now - oldest.next().at > TimeUnit.MILLISECONDS.toNanos(timing.silence)) {
					log.accept("El orquestador no confirma: se reconecta");
					return welcomed;
				}
			}
			return welcomed;
		} finally {
			// Al soltar a propósito se despide; ante un fallo, basta con cortar.
			if (closed) goodbye(socket);
			socket.abort();
		}
	}

	private static void goodbye(WebSocket socket) {
		// La interrupción que pidió el cierre no debe cortar la despedida.
		boolean interrupted = Thread.interrupted();
		try {
			socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(500, TimeUnit.MILLISECONDS);
		} catch (Exception error) {
			interrupted |= error instanceof InterruptedException;
		}
		if (interrupted) Thread.currentThread().interrupt();
	}

	private void fail(String reason) {
		fatal = true;
		log.accept("El orquestador rechaza este cliente (" + reason + "): no se reintenta");
		events.add(new Event.Fatal(reason));
	}

	private void acknowledged(JsonObject body, Map<String, Sent> waiting) {
		String id = body.get("replyTo").getAsString();
		Sent sent = waiting.remove(id);
		if (sent == null) return;
		confirm(sent.at);
		// Antes de quitarlo de los pendientes: quien lea la cola ya ve el rechazo.
		if (body.get("status").getAsString().equals("rejected")) {
			events.add(new Event.Rejected(sent.type, sent.assignment, body.get("reason").getAsString()));
		}
		outbox.remove(id);
	}

	private void confirm(long sentAt) {
		if (confirmed == null || sentAt - confirmed > 0) confirmed = sentAt;
	}

	/** Las asignaciones que los pendientes dan por terminadas. */
	private Set<Long> delivered() {
		Set<Long> closedAssignments = new HashSet<>();
		for (JsonObject message : outbox.pending()) {
			String type = message.get("type").getAsString();
			Long assignment = number(message, "assignment");
			if (assignment != null && (type.equals("TaskCompleted") || type.equals("WorkerStopped"))) closedAssignments.add(assignment);
		}
		return closedAssignments;
	}

	private void transmit(WebSocket socket, JsonObject message, long[] seq, Map<String, Sent> waiting) throws InterruptedException {
		JsonObject numbered = message.deepCopy();
		numbered.addProperty("seq", ++seq[0]);
		waiting.put(message.get("id").getAsString(),
			new Sent(clock.getAsLong(), message.get("type").getAsString(), number(message, "assignment")));
		var listener = tap;
		if (listener != null) listener.accept(true, numbered);
		try {
			socket.sendText(numbered.toString(), true).get(timing.connect, TimeUnit.MILLISECONDS);
		} catch (InterruptedException error) {
			throw error;
		} catch (Exception error) {
			// El cierre, con su motivo, llega por el receptor; si no, vence el silencio.
		}
	}

	private static JsonObject envelope(String type, JsonObject body, Long assignment, Integer generation) {
		JsonObject message = new JsonObject();
		message.addProperty("v", VERSION);
		message.addProperty("id", UUID.randomUUID().toString());
		message.addProperty("type", type);
		message.add("body", body);
		if (assignment != null) message.addProperty("assignment", assignment);
		if (generation != null) message.addProperty("generation", generation);
		return message;
	}

	private static Long number(JsonObject object, String name) {
		JsonElement value = object.get(name);
		return value == null || value.isJsonNull() ? null : value.getAsLong();
	}

	private static final class Listener implements WebSocket.Listener {
		private final BlockingQueue<Object> received;
		private final StringBuilder text = new StringBuilder();

		Listener(BlockingQueue<Object> received) {
			this.received = received;
		}

		@Override
		public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
			text.append(data);
			if (last) {
				received.add(text.toString());
				text.setLength(0);
			}
			socket.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
			received.add(new Closed(reason));
			return null;
		}

		@Override
		public void onError(WebSocket socket, Throwable error) {
			received.add(new Closed(error.getClass().getSimpleName()));
		}
	}
}
