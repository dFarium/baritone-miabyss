package dev.benchclient.sim.dispatch;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * El reparto del orquestador (`Engine.Dispatch.cs`, `Engine.Messages.cs`, `Engine.DispatchLog.cs`) en memoria: mismos
 * mensajes, mismos estados y el mismo registro de cada vuelta. Una instancia por simulación; sin hilos ni reloj: la
 * hora (ms) la da quien simula.
 */
public final class Dispatcher {
	/** Los tiempos de `OrchestratorOptions`, en ms. */
	public record Options(long lease, long heartbeat, long selfStop, long grace, long progressSave, long commandResend,
		long restartHold) {
		public static final Options DEFAULT = new Options(10_000, 2_000, 7_000, 5_000, 5_000, 5_000, 10_000);

		/** Claves `orq.plazoMs`, `orq.latidoMs`, `orq.autoParadaMs`, `orq.margenMs`, `orq.progresoMs`, `orq.reenvioMs`, `orq.esperaReinicioMs`. */
		public static Options of(Map<String, ?> config) {
			return new Options(ms(config, "orq.plazoMs", DEFAULT.lease), ms(config, "orq.latidoMs", DEFAULT.heartbeat),
				ms(config, "orq.autoParadaMs", DEFAULT.selfStop), ms(config, "orq.margenMs", DEFAULT.grace),
				ms(config, "orq.progresoMs", DEFAULT.progressSave), ms(config, "orq.reenvioMs", DEFAULT.commandResend),
				ms(config, "orq.esperaReinicioMs", DEFAULT.restartHold));
		}

		private static long ms(Map<String, ?> config, String key, long fallback) {
			Object value = config.get(key);
			return value == null ? fallback : ((Number) value).longValue();
		}
	}

	/**
	 * `ramp`: lado de la rampa o null. `extra`: el resto de la configuración que recibe el worker (`storage`,
	 * `openings`, `repairWalls`, `server`, `maxBlocksPerSecond`...), que se copia tal cual.
	 */
	public record Project(long id, Plan.Box box, int layerHeight, int sectorSize, int activeWorkers, String ramp,
		int stoneQuota, int cobbleQuota, JsonObject extra) {}

	/** Mensaje para un worker. */
	public record Notice(long worker, String id, String type, JsonObject body, Long assignment, Integer generation) {}

	/** `reason` null: aceptado. */
	public record Reply(String reason, List<Notice> notices) {
		public boolean ok() {
			return reason == null;
		}
	}

	private static final class Sector {
		Layer layer;
		Plan.Ref at;
		Plan.Box box;
		String status = "pending";
		int generation, rework, blocks;
		boolean recheck;
	}

	private static final class Layer {
		int number, minY, maxY;
		String status = "locked";
		/** En orden de z y x, como se registran. */
		final Map<Plan.Ref, Sector> sectors = new TreeMap<>(Comparator.comparingInt(Plan.Ref::iz).thenComparingInt(Plan.Ref::ix));

		Map<Plan.Ref, String> states() {
			Map<Plan.Ref, String> out = new LinkedHashMap<>();
			sectors.forEach((k, v) -> out.put(k, v.status));
			return out;
		}
	}

	private static final class Worker {
		long id, session, stateSeq;
		String name, state = "IDLE";
		boolean dead;
		Layer lastLayer;
		Plan.Ref last;
		long progressSaved = Long.MIN_VALUE / 2;
	}

	private static final class Assignment {
		long id, worker, leaseExpires, ended = -1;
		Sector sector;
		int generation, blocks;
		String kind, endReason;
		boolean logged;

		boolean open() {
			return ended < 0;
		}
	}

	private static final class Command {
		long id, worker, sent;
		String kind;
		boolean acknowledged, superseded;
	}

	private record Idle(Worker worker, Layer layer, Plan.Ref last) {}

	private record Round(Idle idle, List<Plan.Ref> taken, Plan.Ref chosen) {}

	private static final Gson GSON = new Gson();
	private static final Set<String> STATES = Set.of("IDLE", "WAITING_FOR_ASSIGNMENT", "NAVIGATING", "MINING", "COLLECTING_ORES",
		"REPAIRING", "DEPOSITING", "RESTOCKING", "CONSUMING_POTION", "EATING", "RETREATING", "WAITING_FOR_SAFETY",
		"STORAGE_SATURATED", "DEAD", "WAITING_FOR_OPERATOR", "PAUSED", "DISCONNECTED", "ERROR");

	private final Options options;
	private final Project project;
	private final LongSupplier clock;
	private final Consumer<JsonObject> log;
	private final List<Layer> layers = new ArrayList<>();
	private final Map<Long, Worker> workers = new TreeMap<>();
	private final Map<Long, Assignment> assignments = new LinkedHashMap<>();
	private final List<Command> commands = new ArrayList<>();
	private final Map<String, String> inbox = new HashMap<>();
	private final Map<String, Long> deposited = new HashMap<>();
	private String status = "running";
	private int activeWorkers;
	private long holdUntil, sessions, logged;
	private String lastSignature;
	private boolean quotaReached;

	/** El proyecto nace en marcha. `log` recibe cada línea de `reparto.jsonl`. */
	public Dispatcher(Options options, Project project, LongSupplier clock, Consumer<JsonObject> log) {
		this.options = options;
		this.project = project;
		this.clock = clock;
		this.log = log;
		activeWorkers = project.activeWorkers();
		Plan.Box box = project.box();
		int columns = (box.max().x() - box.min().x() + 1) / project.sectorSize();
		int rows = (box.max().z() - box.min().z() + 1) / project.sectorSize();
		if (project.ramp() != null) {
			Plan.Box bounds = Plan.bounds(Plan.ramp(box, project.ramp()));
			Layer layer = layer(Plan.RAMP_LAYER, bounds.min().y(), bounds.max().y());
			sector(layer, new Plan.Ref(0, 0), bounds);
		}
		int number = 0;
		for (int top = box.max().y(); top >= box.min().y(); top -= project.layerHeight()) {
			Layer layer = layer(number++, Math.max(box.min().y(), top - project.layerHeight() + 1), top);
			for (int iz = 0; iz < rows; iz++)
				for (int ix = 0; ix < columns; ix++) {
					int x = box.min().x() + ix * project.sectorSize(), z = box.min().z() + iz * project.sectorSize();
					sector(layer, new Plan.Ref(ix, iz), new Plan.Box(new Plan.Position(x, layer.minY, z),
						new Plan.Position(x + project.sectorSize() - 1, layer.maxY, z + project.sectorSize() - 1)));
				}
		}
		layers.get(0).status = "mining";
	}

	private Layer layer(int number, int minY, int maxY) {
		Layer layer = new Layer();
		layer.number = number;
		layer.minY = minY;
		layer.maxY = maxY;
		layers.add(layer);
		return layer;
	}

	private static void sector(Layer layer, Plan.Ref at, Plan.Box box) {
		Sector sector = new Sector();
		sector.layer = layer;
		sector.at = at;
		sector.box = box;
		layer.sectors.put(at, sector);
	}

	public void addWorker(long id, String name) {
		Worker worker = new Worker();
		worker.id = id;
		worker.name = name;
		workers.put(id, worker);
	}

	public String status() {
		return status;
	}

	/** Cuántos pueden trabajar a la vez. */
	public void activeWorkers(int value) {
		activeWorkers = value;
	}

	/** Como al arrancar tras un corte, con asignaciones abiertas. */
	public void holdIfInterrupted() {
		if (assignments.values().stream().anyMatch(Assignment::open)) holdUntil = clock.getAsLong() + options.restartHold();
	}

	/** La bienvenida: la asignación que devuelve es la única que el worker puede seguir haciendo. */
	public List<Notice> register(long workerId) {
		Worker worker = workers.get(workerId);
		worker.session = ++sessions;
		long now = clock.getAsLong();
		JsonObject body = new JsonObject();
		body.addProperty("workerId", workerId);
		body.addProperty("sessionId", worker.session);
		JsonObject timings = new JsonObject();
		timings.addProperty("heartbeatSeconds", options.heartbeat() / 1000.0);
		timings.addProperty("selfStopSeconds", options.selfStop() / 1000.0);
		timings.addProperty("leaseSeconds", options.lease() / 1000.0);
		body.add("timings", timings);
		if (active()) {
			body.add("config", config());
			for (Assignment a : assignments.values())
				if (a.worker == workerId && a.open() && a.leaseExpires > now) {
					a.leaseExpires = Math.max(a.leaseExpires, now + options.lease());
					JsonObject current = new JsonObject();
					current.addProperty("assignmentId", a.id);
					current.addProperty("generation", a.generation);
					current.add("task", task(a));
					body.add("assignment", current);
				}
		}
		List<Notice> out = new ArrayList<>();
		out.add(new Notice(workerId, "welcome-" + worker.session, "Welcome", body, null, null));
		for (Command c : commands)
			if (c.worker == workerId && !c.acknowledged && !c.superseded) {
				c.sent = now;
				out.add(notice(c));
			}
		return out;
	}

	private boolean active() {
		return status.equals("running") || status.equals("paused");
	}

	private JsonObject config() {
		JsonObject c = project.extra() == null ? new JsonObject() : project.extra().deepCopy();
		long stone = deposited.getOrDefault("minecraft:stone", 0L), cobble = deposited.getOrDefault("minecraft:cobblestone", 0L);
		c.addProperty("projectId", project.id());
		c.addProperty("projectStatus", status);
		c.addProperty("revision", 1);
		c.addProperty("activeWorkers", activeWorkers);
		if (!c.has("maxBlocksPerSecond")) c.addProperty("maxBlocksPerSecond", 20);
		c.addProperty("stoneQuota", project.stoneQuota());
		c.addProperty("stoneDeposited", stone);
		c.addProperty("stoneReached", stone >= project.stoneQuota());
		c.addProperty("cobbleQuota", project.cobbleQuota());
		c.addProperty("cobbleDeposited", cobble);
		c.addProperty("cobbleReached", cobble >= project.cobbleQuota());
		c.addProperty("quotaReached", stone >= project.stoneQuota() && cobble >= project.cobbleQuota());
		c.add("box", GSON.toJsonTree(project.box()));
		c.addProperty("layerHeight", project.layerHeight());
		c.addProperty("sectorSize", project.sectorSize());
		for (String list : new String[] {"storage", "openings"}) if (!c.has(list)) c.add(list, new JsonArray());
		if (!c.has("repairWalls")) c.addProperty("repairWalls", true);
		if (project.ramp() != null) c.add("ramp", GSON.toJsonTree(Plan.ramp(project.box(), project.ramp())));
		return c;
	}

	private JsonObject task(Assignment a) {
		JsonObject body = new JsonObject();
		body.addProperty("kind", a.kind);
		body.addProperty("projectId", project.id());
		body.addProperty("layer", a.sector.layer.number);
		body.add("sector", GSON.toJsonTree(a.sector.at));
		body.add("box", GSON.toJsonTree(a.sector.box));
		if (a.sector.layer.number == Plan.RAMP_LAYER) body.addProperty("ramp", true);
		return body;
	}

	private Layer open() {
		return layers.stream().filter(l -> l.status.equals("mining") || l.status.equals("verifying")).findFirst().orElse(null);
	}

	private long busy() {
		return assignments.values().stream().filter(Assignment::open).count();
	}

	private Assignment openOf(long worker) {
		return assignments.values().stream().filter(a -> a.open() && a.worker == worker).findFirst().orElse(null);
	}

	/** Una vuelta de reparto entre los conectados que no tengan nada. */
	public List<Notice> dispatch(Collection<Long> connected) {
		List<Notice> notices = new ArrayList<>();
		if (connected.isEmpty()) return notices;
		if (clock.getAsLong() < holdUntil) {
			log(connected, List.of(), "espera tras reinicio");
			return notices;
		}
		List<Round> rounds = new ArrayList<>();
		if (!status.equals("running")) {
			log(connected, rounds, active() ? status : "sin proyecto en marcha");
			return notices;
		}
		List<Idle> idle = workers.values().stream()
			.filter(w -> connected.contains(w.id) && !w.dead && !w.state.equals("DEAD")
				&& !w.state.equals("WAITING_FOR_OPERATOR") && !w.state.equals("ERROR") && openOf(w.id) == null)
			.map(w -> new Idle(w, w.lastLayer, w.last)).toList();
		Layer layer = open();
		long busy = busy();
		if (!idle.isEmpty() && busy < activeWorkers && layer != null) {
			Map<Plan.Ref, String> states = layer.states();
			Set<Plan.Ref> free = new HashSet<>(layer.sectors.keySet());
			List<Plan.Ref> taken = new ArrayList<>();
			for (Idle worker : idle) {
				if (busy >= activeWorkers) break;
				List<Plan.Ref> before = List.copyOf(taken);
				Plan.Ref chosen = choose(free, states, layer, worker);
				rounds.add(new Round(worker, before, chosen));
				if (chosen == null) continue;
				free.remove(chosen);
				taken.add(chosen);
				notices.add(assign(layer.sectors.get(chosen), worker.worker()));
				busy++;
			}
			log(connected, rounds, null, layer, states, taken);
			return notices;
		}
		log(connected, rounds, null);
		return notices;
	}

	/** El libre y alcanzable más cercano al último del worker; los repasos solo existen con el piso en repaso. */
	private static Plan.Ref choose(Set<Plan.Ref> free, Map<Plan.Ref, String> states, Layer layer, Idle worker) {
		Set<Plan.Ref> reachable = worker.layer() == layer ? Plan.reachable(states, worker.last()) : null;
		return free.stream()
			.filter(r -> states.get(r).equals("pending") || states.get(r).equals("mined") && layer.status.equals("verifying"))
			.filter(r -> reachable == null || reachable.contains(r))
			.min(Comparator.<Plan.Ref>comparingLong(r -> distance(r, worker.last())).thenComparingInt(Plan.Ref::iz)
				.thenComparingInt(Plan.Ref::ix))
			.orElse(null);
	}

	private static long distance(Plan.Ref a, Plan.Ref last) {
		if (last == null) return 0;
		long dx = a.ix() - last.ix(), dz = a.iz() - last.iz();
		return dx * dx + dz * dz;
	}

	private Notice assign(Sector sector, Worker worker) {
		Assignment a = new Assignment();
		a.id = assignments.size() + 1;
		a.sector = sector;
		a.worker = worker.id;
		a.kind = sector.status.equals("pending") ? "mine" : "verify";
		a.generation = ++sector.generation;
		a.leaseExpires = clock.getAsLong() + options.lease();
		sector.status = a.kind.equals("mine") ? "mining" : "verifying";
		sector.recheck = false;
		assignments.put(a.id, a);
		worker.lastLayer = sector.layer;
		worker.last = sector.at;
		return new Notice(worker.id, "assign-" + a.id, "TaskAssigned", task(a), a.id, a.generation);
	}

	/** Libera lo vencido hace más que el margen. */
	public void sweep() {
		long limit = clock.getAsLong() - options.grace();
		for (Assignment a : assignments.values())
			if (a.open() && a.leaseExpires <= limit) {
				end(a, "expired");
				release(a);
			}
	}

	private void end(Assignment a, String reason) {
		a.ended = clock.getAsLong();
		a.endReason = reason;
	}

	private static void release(Assignment a) {
		if (a.sector.generation == a.generation) a.sector.status = a.kind.equals("mine") ? "pending" : "mined";
	}

	/** Aplica un mensaje del worker una sola vez: un id repetido recibe la misma respuesta. */
	public Reply handle(long workerId, String messageId, long seq, String type, JsonObject body, Long assignment,
		Integer generation) {
		String key = workerId + " " + messageId;
		if (inbox.containsKey(key)) return new Reply(inbox.get(key), List.of());
		List<Notice> notices = new ArrayList<>();
		Assignment a = assignment == null ? null : assignments.get(assignment);
		boolean mine = a != null && a.worker == workerId && generation != null && a.generation == generation;
		long now = clock.getAsLong();
		String reason;
		try {
			reason = switch (type) {
				case "Heartbeat" -> heartbeat(assignment, mine, a, now);
				case "TaskAcknowledged" -> mine && a.open() && a.leaseExpires > now ? null : failure(mine, a);
				case "TaskProgress" -> progress(workerId, body.get("blocksCleared").getAsInt(), mine, a, now);
				case "TaskCompleted" -> complete(body, mine, a);
				case "WorkerStateChanged" -> state(workers.get(workerId), seq, body);
				case "DepositMade" -> deposit(body, notices);
				case "WorkerStopped" -> stopped(workers.get(workerId), body, assignment, mine, a);
				case "CommandAcknowledged" -> acknowledge(workerId, body.get("commandId").getAsLong());
				default -> "unknown_type";
			};
		} catch (RuntimeException invalid) {
			reason = "invalid_message";
		}
		inbox.put(key, reason);
		return new Reply(reason, notices);
	}

	private static String failure(boolean mine, Assignment a) {
		return mine && a.open() ? "lease_expired" : "stale_assignment";
	}

	private String heartbeat(Long assignment, boolean mine, Assignment a, long now) {
		if (assignment == null) return null;
		if (mine && a.open() && a.leaseExpires > now) {
			if (status.equals("stopped")) return "project_stopped";
			a.leaseExpires = Math.max(a.leaseExpires, now + options.lease());
			return null;
		}
		return failure(mine, a);
	}

	private String progress(long workerId, int blocks, boolean mine, Assignment a, long now) {
		if (blocks < 0) return "invalid_message";
		if (!mine || !a.open() || a.leaseExpires <= now) return failure(mine, a);
		Worker worker = workers.get(workerId);
		if (worker.progressSaved > now - options.progressSave()) return null;
		worker.progressSaved = now;
		a.blocks = Math.max(a.blocks, blocks);
		if (a.sector.generation == a.generation) a.sector.blocks = Math.max(a.sector.blocks, blocks);
		return null;
	}

	private String complete(JsonObject body, boolean mine, Assignment a) {
		int blocks = body.get("blocksCleared").getAsInt();
		if (blocks < 0) return "invalid_message";
		if (!mine) return "stale_assignment";
		boolean verify = a.kind.equals("verify");
		if (verify && !body.has("clean")) return "invalid_message";
		// Vale vencido el plazo mientras nadie más haya tomado el sector.
		boolean expired = !a.open() && "expired".equals(a.endReason) && a.sector.status.equals(verify ? "mined" : "pending");
		if (a.sector.generation != a.generation || !a.open() && !expired) return "stale_assignment";
		end(a, "completed");
		a.blocks = Math.max(a.blocks, blocks);
		Sector sector = a.sector;
		sector.status = !verify ? "mined" : !body.get("clean").getAsBoolean() ? "pending" : sector.recheck ? "mined" : "verified";
		sector.blocks = Math.max(sector.blocks, blocks);
		if (sector.status.equals("pending")) sector.rework++;
		if (!verify && sector.layer.status.equals("verifying"))
			// Excavar con el piso en repaso puede soltar mineral en los vecinos.
			for (Sector n : sector.layer.sectors.values())
				if (n != sector && Math.abs(n.at.ix() - sector.at.ix()) <= 1 && Math.abs(n.at.iz() - sector.at.iz()) <= 1
					&& Plan.excavated(n.status)) {
					n.recheck = true;
					if (n.status.equals("verified")) n.status = "mined";
				}
		advance();
		return null;
	}

	private void advance() {
		for (Layer l : layers)
			if (l.status.equals("mining") && l.sectors.values().stream().noneMatch(s -> s.status.equals("pending") || s.status.equals("mining")))
				l.status = "verifying";
		boolean closed = false;
		for (Layer l : layers)
			if (l.status.equals("verifying") && l.sectors.values().stream().allMatch(s -> s.status.equals("verified"))) {
				l.status = "verified";
				closed = true;
			}
		if (!closed) return;
		Layer next = layers.stream().filter(l -> l.status.equals("locked")).findFirst().orElse(null);
		if (next != null) next.status = "mining";
		else if (active()) status = "completed";
	}

	private String state(Worker worker, long seq, JsonObject body) {
		String state = body.get("state").getAsString();
		if (!STATES.contains(state)) return "invalid_message";
		// Un estado que llega tarde no pisa al más nuevo de la misma sesión.
		if (seq > worker.stateSeq || worker.stateSeq == 0) {
			worker.state = state;
			worker.stateSeq = seq;
		}
		return null;
	}

	private String deposit(JsonObject body, List<Notice> notices) {
		if (body.get("projectId").getAsLong() != project.id()) return "unknown_project";
		JsonObject before = config();
		for (JsonElement e : body.getAsJsonArray("items")) {
			long count = e.getAsJsonObject().get("count").getAsLong();
			if (count <= 0 || count > 100_000) return "invalid_message";
		}
		for (JsonElement e : body.getAsJsonArray("items"))
			deposited.merge(e.getAsJsonObject().get("item").getAsString(), e.getAsJsonObject().get("count").getAsLong(), Long::sum);
		JsonObject after = config();
		boolean stone = !before.get("stoneReached").getAsBoolean() && after.get("stoneReached").getAsBoolean();
		boolean cobble = !before.get("cobbleReached").getAsBoolean() && after.get("cobbleReached").getAsBoolean();
		boolean both = !quotaReached && after.get("quotaReached").getAsBoolean();
		quotaReached |= both;
		if (stone || cobble || both)
			notices.addAll(configNotices("quota-" + (after.get("stoneReached").getAsBoolean() ? 1 : 0)
				+ (after.get("cobbleReached").getAsBoolean() ? 1 : 0)));
		return null;
	}

	private List<Notice> configNotices(String cause) {
		if (!active()) return List.of();
		JsonObject config = config();
		return workers.keySet().stream()
			.map(w -> new Notice(w, "config-" + project.id() + "-1-" + cause, "ConfigurationChanged", config, null, null)).toList();
	}

	private String stopped(Worker worker, JsonObject body, Long assignment, boolean mine, Assignment a) {
		// La muerte vale aunque la asignación ya no sea suya.
		if (body.get("reason").getAsString().equals("dead")) {
			worker.dead = true;
			commands.stream().filter(c -> c.worker == worker.id && c.kind.equals("reactivate") && !c.acknowledged)
				.forEach(c -> c.superseded = true);
		}
		if (assignment == null) return null;
		if (!mine || !a.open()) return "stale_assignment";
		end(a, "stopped");
		release(a);
		return null;
	}

	private String acknowledge(long worker, long id) {
		for (Command c : commands)
			if (c.id == id && c.worker == worker) {
				c.acknowledged = true;
				return null;
			}
		return "unknown_command";
	}

	/** `pause`, `resume` o `stop`. */
	public List<Notice> change(String action) {
		if (!active()) throw new IllegalStateException("el proyecto está " + status);
		status = action.equals("pause") ? "paused" : action.equals("resume") ? "running" : "stopped";
		commands.stream().filter(c -> !c.acknowledged && !c.kind.equals("reactivate")).forEach(c -> c.superseded = true);
		List<Notice> out = new ArrayList<>();
		for (long w : workers.keySet()) out.add(notice(command(w, action)));
		if (!action.equals("stop")) out.addAll(configNotices(action + "-" + clock.getAsLong()));
		return out;
	}

	public List<Notice> reactivate(long workerId) {
		Worker worker = workers.get(workerId);
		if (!worker.dead) throw new IllegalStateException("el worker no está detenido por una muerte");
		worker.dead = false;
		return List.of(notice(command(workerId, "reactivate")));
	}

	private Command command(long worker, String kind) {
		Command c = new Command();
		c.id = commands.size() + 1;
		c.worker = worker;
		c.kind = kind;
		c.sent = clock.getAsLong();
		commands.add(c);
		return c;
	}

	private Notice notice(Command c) {
		JsonObject body = new JsonObject();
		body.addProperty("commandId", c.id);
		body.addProperty("command", c.kind);
		body.addProperty("projectId", project.id());
		return new Notice(c.worker, "cmd-" + c.id, "CommandIssued", body, null, null);
	}

	public List<Notice> commandsToResend(Collection<Long> connected) {
		long now = clock.getAsLong();
		List<Notice> out = new ArrayList<>();
		for (Command c : commands)
			if (connected.contains(c.worker) && !c.acknowledged && !c.superseded && c.sent <= now - options.commandResend()) {
				c.sent = now;
				out.add(notice(c));
			}
		return out;
	}

	private void log(Collection<Long> connected, List<Round> rounds, String reason) {
		Layer layer = open();
		log(connected, rounds, reason, layer, layer == null ? Map.of() : layer.states(), List.of());
	}

	/** Añade una línea si la situación cambió, se asignó algo o se cerró una asignación. */
	private void log(Collection<Long> connected, List<Round> rounds, String reason, Layer layer, Map<Plan.Ref, String> states,
		List<Plan.Ref> allTaken) {
		if (log == null) return;
		JsonArray closed = new JsonArray();
		List<Assignment> ended = assignments.values().stream().filter(a -> !a.open() && !a.logged).toList();
		for (Assignment a : ended) {
			JsonObject c = new JsonObject();
			c.addProperty("id", a.id);
			c.addProperty("worker", a.worker);
			c.addProperty("tipo", a.kind);
			c.add("sector", pair(a.sector.at));
			c.addProperty("fin", a.endReason);
			closed.add(c);
		}
		if (reason == null && !status.equals("running")) reason = status;
		long busy = busy();
		JsonArray decisions = new JsonArray();
		for (Worker w : workers.values()) {
			if (!connected.contains(w.id)) continue;
			Round round = rounds.stream().filter(r -> r.idle().worker() == w).findFirst().orElse(null);
			if (round == null && openOf(w.id) != null) continue;
			Idle idle = round != null ? round.idle() : new Idle(w, w.lastLayer, w.last);
			String why = round != null ? null
				: reason != null ? reason
				: w.dead ? "muerto"
				: w.state.equals("DEAD") || w.state.equals("WAITING_FOR_OPERATOR") || w.state.equals("ERROR") ? "estado " + w.state
				: layer == null ? "no hay piso abierto"
				: busy >= activeWorkers ? "límite de activos"
				: "sin turno";
			decisions.add(decision(idle, layer, states, round != null ? round.taken() : allTaken,
				round == null ? null : round.chosen(), why));
		}
		JsonObject body = new JsonObject();
		body.addProperty("proyecto", project.id());
		body.addProperty("estado", status);
		body.addProperty("motivo", reason);
		if (layer == null) body.add("piso", JsonNull.INSTANCE);
		else {
			JsonObject floor = new JsonObject();
			floor.addProperty("numero", layer.number);
			floor.addProperty("estado", layer.status);
			body.add("piso", floor);
		}
		body.addProperty("limite", activeWorkers);
		JsonArray sectors = new JsonArray();
		states.forEach((at, state) -> {
			JsonObject s = new JsonObject();
			s.add("sector", pair(at));
			s.addProperty("estado", state);
			sectors.add(s);
		});
		body.add("sectores", sectors);
		JsonArray list = new JsonArray();
		for (Worker w : workers.values()) {
			JsonObject o = new JsonObject();
			o.addProperty("id", w.id);
			o.addProperty("nombre", w.name);
			o.addProperty("conectado", connected.contains(w.id));
			o.addProperty("estado", w.state);
			o.addProperty("muerto", w.dead);
			o.add("ultimo", w.last == null ? JsonNull.INSTANCE : pair(w.last));
			o.addProperty("ultimoPiso", w.lastLayer == null ? null : (Number) (layers.indexOf(w.lastLayer) + 1));
			Assignment a = openOf(w.id);
			if (a == null) o.add("asignacion", JsonNull.INSTANCE);
			else {
				JsonObject x = new JsonObject();
				x.addProperty("id", a.id);
				x.addProperty("tipo", a.kind);
				x.add("sector", pair(a.sector.at));
				o.add("asignacion", x);
			}
			list.add(o);
		}
		body.add("workers", list);
		body.add("decisiones", decisions);
		String signature = body.toString();
		if (closed.isEmpty() && signature.equals(lastSignature)) return;
		lastSignature = signature;
		ended.forEach(a -> a.logged = true);
		body.addProperty("k", "reparto");
		body.addProperty("t", logged++);
		body.addProperty("ms", clock.getAsLong());
		body.add("cerradas", closed);
		log.accept(body);
	}

	private static JsonArray pair(Plan.Ref at) {
		JsonArray out = new JsonArray();
		out.add(at.ix());
		out.add(at.iz());
		return out;
	}

	private static JsonObject decision(Idle idle, Layer layer, Map<Plan.Ref, String> states, List<Plan.Ref> taken,
		Plan.Ref chosen, String reason) {
		boolean onFoot = layer != null && idle.layer() == layer;
		Set<Plan.Ref> reachable = onFoot ? Plan.reachable(states, idle.last()) : null;
		Plan.Ref last = idle.last();
		List<Plan.Ref> order = states.keySet().stream().sorted(Comparator.<Plan.Ref>comparingLong(r -> distance(r, last))
			.thenComparingInt(Plan.Ref::iz).thenComparingInt(Plan.Ref::ix)).toList();
		JsonObject out = new JsonObject();
		out.addProperty("of", "sector");
		out.addProperty("h", "cercano@1");
		out.addProperty("worker", idle.worker().id);
		out.add("desde", last == null ? JsonNull.INSTANCE : pair(last));
		JsonObject in = new JsonObject();
		in.addProperty("arriba", !onFoot);
		in.addProperty("repaso", layer != null && layer.status.equals("verifying"));
		out.add("en", in);
		JsonArray candidates = new JsonArray();
		for (Plan.Ref at : order) {
			String state = states.get(at);
			String discarded = taken.contains(at) || state.equals("mining") || state.equals("verifying") ? "ocupado"
				: state.equals("verified") ? "verificado"
				: state.equals("mined") && !(layer != null && layer.status.equals("verifying")) ? "espera al repaso"
				: reachable != null && !reachable.contains(at) ? "inalcanzable" : null;
			JsonObject c = new JsonObject();
			c.add("sector", pair(at));
			c.addProperty("estado", state);
			JsonArray score = new JsonArray();
			score.add(distance(at, last));
			score.add(at.iz());
			score.add(at.ix());
			c.add("s", score);
			if (discarded != null) c.addProperty("x", discarded);
			candidates.add(c);
		}
		out.add("cand", candidates);
		int index = chosen == null ? -1 : order.indexOf(chosen);
		out.addProperty("a", index < 0 ? null : (Number) index);
		out.addProperty("motivo", index >= 0 ? null : reason != null ? reason : "sin sector libre y alcanzable");
		return out;
	}
}
