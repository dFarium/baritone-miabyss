package dev.benchclient.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * La asignación, las órdenes y la configuración vigentes; decide si se puede excavar. Solo se usa desde el hilo del
 * tick. Ver docs/12-mod-y-orquestador.md.
 */
public final class AssignedWork {
	/** La salida hacia el orquestador: en el juego, `Link`. */
	public interface Port {
		void send(String type, JsonObject body, Long assignment, Integer generation);

		/** La asignación que llevan los latidos, o null. */
		void holding(Long assignment, Integer generation);

		/** Cuándo se envió el último mensaje confirmado, o null. */
		Long confirmedNanos();
	}

	/** Caja de bloques con ambos extremos incluidos. */
	public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		static Box of(JsonObject box) {
			JsonObject min = box.getAsJsonObject("min");
			JsonObject max = box.getAsJsonObject("max");
			return new Box(min.get("x").getAsInt(), min.get("y").getAsInt(), min.get("z").getAsInt(),
				max.get("x").getAsInt(), max.get("y").getAsInt(), max.get("z").getAsInt());
		}
	}

	/** `ramp`: no es un sector, es la rampa al fondo (docs/08); sus casillas van en la configuración. */
	public record Assignment(long id, int generation, String kind, long projectId, int layer, int ix, int iz, Box box,
		boolean ramp) {
		public boolean verify() {
			return kind.equals("verify");
		}

		private static Assignment of(long id, int generation, JsonObject task) {
			JsonObject sector = task.getAsJsonObject("sector");
			return new Assignment(id, generation, task.get("kind").getAsString(), task.get("projectId").getAsLong(),
				task.get("layer").getAsInt(), sector.get("ix").getAsInt(), sector.get("iz").getAsInt(),
				Box.of(task.getAsJsonObject("box")), task.has("ramp") && task.get("ramp").getAsBoolean());
		}
	}

	private static final Set<String> LOST = Set.of("stale_assignment", "lease_expired", "project_stopped");
	private static final long PROGRESS_NANOS = 5_000_000_000L;

	private final Port port;
	private final LongSupplier clock;
	private Assignment current;
	/** La que se toma cuando se termine de soltar la actual. */
	private Assignment next;
	/** Motivo por el que se está soltando la actual, o null. */
	private String dropping;
	private boolean paused;
	/** Asignaciones entregadas o soltadas: si vuelven a llegar, se ignoran. */
	private final Set<Long> closed = new HashSet<>();
	/** Órdenes que se confirman cuando el worker esté quieto. */
	private final List<Long> commands = new ArrayList<>();
	private JsonObject config;
	private long selfStopNanos = 7_000_000_000L;
	private Long progressed;
	private String state;
	private String fatal;
	private long workerId;
	/** Murió: no trabaja hasta que el usuario lo reactive. */
	private boolean dead;
	private boolean reactivated;

	public AssignedWork(Port port, LongSupplier clock) {
		this.port = port;
		this.clock = clock;
	}

	public void receive(Link.Event event) {
		switch (event) {
			case Link.Event.Welcome welcome -> welcome(welcome);
			case Link.Event.Message message -> message(message);
			case Link.Event.Rejected rejected -> {
				if (current != null && rejected.assignment() != null && rejected.assignment() == current.id
					&& LOST.contains(rejected.reason())) drop(rejected.reason());
			}
			case Link.Event.Fatal end -> {
				fatal = end.reason();
				next = null;
				if (current != null) drop(end.reason());
			}
		}
	}

	private void welcome(Link.Event.Welcome welcome) {
		JsonObject body = welcome.body();
		selfStopNanos = (long) (body.getAsJsonObject("timings").get("selfStopSeconds").getAsDouble() * 1e9);
		config = body.getAsJsonObject("config");
		if (body.has("workerId")) workerId = body.get("workerId").getAsLong();
		paused = config != null && config.get("projectStatus").getAsString().equals("paused");
		closed.addAll(welcome.closed());
		Assignment given = null;
		if (body.has("assignment")) {
			JsonObject assignment = body.getAsJsonObject("assignment");
			given = Assignment.of(assignment.get("assignmentId").getAsLong(), assignment.get("generation").getAsInt(),
				assignment.getAsJsonObject("task"));
			if (closed.contains(given.id)) given = null;
		}
		if (current != null && given != null && current.id == given.id) {
			next = null;
			return;
		}
		next = given;
		if (current != null) drop("reconnect");
		else adopt();
	}

	private void message(Link.Event.Message message) {
		switch (message.type()) {
			case "TaskAssigned" -> {
				Assignment given = Assignment.of(message.assignment(), message.generation(), message.body());
				if (closed.contains(given.id) || current != null && current.id == given.id) return;
				next = given;
				if (current != null) drop("reassigned");
				else adopt();
			}
			case "CommandIssued" -> command(message.body().get("commandId").getAsLong(),
				message.body().get("command").getAsString());
			case "ConfigurationChanged" -> config = message.body();
			default -> {}
		}
	}

	private void command(long id, String command) {
		switch (command) {
			case "pause" -> paused = true;
			case "resume" -> {
				paused = false;
				acknowledge(id);
				return;
			}
			case "reactivate" -> {
				// Se confirma ya: detrás puede venir el trabajo nuevo.
				if (dead) reactivated = true;
				dead = false;
				acknowledge(id);
				return;
			}
			case "stop" -> {
				next = null;
				if (current != null) drop("stop");
			}
			// Una orden desconocida no se confirma.
			default -> {
				return;
			}
		}
		if (!commands.contains(id)) commands.add(id);
	}

	private void acknowledge(long id) {
		JsonObject body = new JsonObject();
		body.addProperty("commandId", id);
		port.send("CommandAcknowledged", body, null, null);
	}

	private void drop(String reason) {
		if (dropping == null) dropping = reason;
	}

	private void adopt() {
		current = next;
		next = null;
		dropping = null;
		progressed = null;
		if (current == null) return;
		// Un reparto que ya venía en camino al morir se devuelve.
		if (dead) {
			stopped("dead", current.id, current.generation);
			close();
			return;
		}
		port.holding(current.id, current.generation);
		port.send("TaskAcknowledged", new JsonObject(), current.id, current.generation);
	}

	/** Lo que se soltó no vuelve: aunque llegue una confirmación atrasada. */
	private void expire() {
		if (current == null || dropping != null) return;
		Long confirmed = port.confirmedNanos();
		if (confirmed == null || clock.getAsLong() - confirmed >= selfStopNanos) drop("lease_expired");
	}

	/** La asignación vigente, o null. Sin ella no se rompe ni un bloque: preguntar antes de cada tick. */
	public Assignment assignment() {
		expire();
		return dropping == null ? current : null;
	}

	public boolean paused() {
		return paused;
	}

	/** Cada tick. `still`: el worker no está haciendo nada y el jugador está parado. */
	public void update(boolean still) {
		expire();
		if (!still) return;
		if (dropping != null) {
			stopped(dropping, current.id, current.generation);
			close();
		}
		commands.forEach(this::acknowledge);
		commands.clear();
	}

	private void stopped(String reason, Long assignment, Integer generation) {
		JsonObject body = new JsonObject();
		body.addProperty("reason", reason);
		port.send("WorkerStopped", body, assignment, generation);
	}

	/** El worker murió: avisa enseguida, con o sin asignación, y suelta el sector. */
	public void die() {
		dead = true;
		reactivated = false;
		next = null;
		if (current == null) {
			stopped("dead", null, null);
			return;
		}
		stopped("dead", current.id, current.generation);
		close();
	}

	/** Ya estaba muerto al abrir el juego: se avisó entonces. */
	public void restoreDead() {
		dead = true;
	}

	public boolean dead() {
		return dead;
	}

	/** True una sola vez tras la orden de reactivación. */
	public boolean takeReactivation() {
		boolean taken = reactivated;
		reactivated = false;
		return taken;
	}

	public long workerId() {
		return workerId;
	}

	public boolean projectPaused() {
		return config != null && config.get("projectStatus").getAsString().equals("paused");
	}

	/** Un aviso al usuario que no es un cambio de estado. */
	public void alert(String alert) {
		JsonObject body = new JsonObject();
		body.addProperty("state", state == null ? "WAITING_FOR_ASSIGNMENT" : state);
		body.addProperty("alert", alert);
		port.send("WorkerStateChanged", body, null, null);
	}

	/** Entrega la asignación. `clean` solo en un repaso; si no, null. */
	public void completed(int blocksCleared, Boolean clean) {
		if (current == null || dropping != null) return;
		JsonObject body = new JsonObject();
		body.addProperty("blocksCleared", blocksCleared);
		if (current.verify()) body.addProperty("clean", clean);
		port.send("TaskCompleted", body, current.id, current.generation);
		close();
	}

	private void close() {
		closed.add(current.id);
		current = null;
		port.holding(null, null);
		adopt();
	}

	/** Ha pasado lo bastante desde el último avance como para enviar otro. */
	public boolean progressDue() {
		return current != null && dropping == null && (progressed == null || clock.getAsLong() - progressed >= PROGRESS_NANOS);
	}

	public void progress(int blocksCleared, int x, int y, int z) {
		if (!progressDue()) return;
		progressed = clock.getAsLong();
		JsonObject position = new JsonObject();
		position.addProperty("x", x);
		position.addProperty("y", y);
		position.addProperty("z", z);
		JsonObject body = new JsonObject();
		body.addProperty("blocksCleared", blocksCleared);
		body.add("position", position);
		port.send("TaskProgress", body, current.id, current.generation);
	}

	/** Avisa el estado del worker cuando cambia. */
	public void state(String value) {
		state(value, null);
	}

	/** Con un aviso, los dos van juntos: así el orquestador sabe por qué se está esperando y no avisa dos veces. */
	public void state(String value, String alert) {
		if (alert == null && value.equals(state)) return;
		state = value;
		JsonObject body = new JsonObject();
		body.addProperty("state", value);
		if (alert != null) body.addProperty("alert", alert);
		port.send("WorkerStateChanged", body, null, null);
	}

	/** Lo entregado en un depósito, por nombre de objeto. */
	public void deposited(Map<String, Integer> items) {
		if (config == null || items.isEmpty()) return;
		JsonArray list = new JsonArray();
		items.forEach((item, count) -> {
			JsonObject entry = new JsonObject();
			entry.addProperty("item", item);
			entry.addProperty("count", count);
			list.add(entry);
		});
		JsonObject body = new JsonObject();
		body.addProperty("projectId", config.get("projectId").getAsLong());
		body.add("items", list);
		port.send("DepositMade", body, null, null);
	}

	/** La configuración del proyecto tal como llega, o null. */
	public JsonObject config() {
		return config;
	}

	/** El servidor de destino del proyecto, o null si no se pide ninguno. */
	public String server() {
		return config == null || !config.has("server") ? null : config.get("server").getAsString();
	}

	/** La caja del proyecto, o null. */
	public Box projectBox() {
		return config == null ? null : Box.of(config.getAsJsonObject("box"));
	}

	public double maxBlocksPerSecond() {
		return config == null ? 20 : config.get("maxBlocksPerSecond").getAsDouble();
	}

	/** Por qué el orquestador no admite a este cliente, o null. */
	public String fatal() {
		return fatal;
	}
}
