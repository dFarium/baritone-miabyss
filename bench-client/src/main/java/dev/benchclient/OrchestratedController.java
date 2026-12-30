package dev.benchclient;

import dev.benchclient.core.Params;
import java.util.Map;
import java.util.HashMap;
import dev.benchclient.core.Decisions;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.core.AssignedWork;
import dev.benchclient.core.ChestChoice;
import dev.benchclient.core.Deposit;
import dev.benchclient.core.Flood;
import dev.benchclient.core.Link;
import dev.benchclient.core.Outbox;
import dev.benchclient.core.Pace;
import dev.benchclient.core.PickChoice;
import dev.benchclient.core.ServerMatch;
import dev.benchclient.core.Supplies;
import dev.benchclient.core.Task;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Uplink;
import java.util.function.LongSupplier;
import dev.benchclient.core.Vitals;
import dev.benchclient.core.Walls;
import dev.benchclient.core.Worker;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * El worker que obedece al orquestador: excava o repasa el sector asignado y, sin asignación vigente, no rompe
 * nada. Ver docs/12-mod-y-orquestador.md.
 */
final class OrchestratedController implements Controller {
	/** Como en `WorkerController`: por debajo, el jugador está parado. */
	private final double STILL;
	private final int LANE_WIDTH;
	/** Cuánto vale una inundación para `onFoot`, y su tope de casillas. */
	private final long SCAN_NANOS;
	private final int SCAN_CELLS;
	private final int SCAN_MARGIN;
	/** Sin sector asignado tanto tiempo (10 s), lo que lleve se entrega. */
	private final int UNASSIGNED_TICKS;

	/** Desde dónde se entra a un sector ya bajado y en qué sentido se recorre. */
	record Side(double x, double z, int forward, boolean leftToRight) {}

	private final Game mc;
	private final Uplink link;
	private final AssignedWork work;
	private final Worker worker = new Worker();
	private final Pace pace = new Pace();
	/** Null sin cofres en la configuración. */
	private DepositTask deposit;
	private List<DepositTask.Depot> depots = List.of();
	/** La mesa de trabajo del depósito, o null. */
	private DepositTask.Depot table;
	/** Los cofres con picos de recambio. */
	private final List<DepositTask.Depot> tools = new ArrayList<>();
	/** Los cofres de pociones y de comida. */
	private final List<DepositTask.Depot> potions = new ArrayList<>();
	private final List<DepositTask.Depot> food = new ArrayList<>();
	private final ConsumeTask consume;
	/** Avisos de este tick, que salen junto al estado. */
	private final ArrayDeque<String> alerts = new ArrayDeque<>();
	private final Supplies.Once noPick = new Supplies.Once();
	private final Supplies.Once storageFull = new Supplies.Once();
	private final Supplies.Once wrongServer = new Supplies.Once();
	/** El juego está en otro servidor que el del proyecto: no se trabaja. */
	private boolean elsewhere;
	/** Los sitios y accesos de la configuración con los que se montó lo de abajo. */
	private JsonElement builtStorage;
	private JsonElement builtOpenings;
	private final SafetyTask safety;
	/** Los sitios del cuarto seguro; vacía sin cuarto. */
	private List<DepositTask.Depot> safes = List.of();
	private DepositTask.Depot safe;
	/** Existe mientras el worker está muerto: así cerrar el juego no lo reactiva. */
	private final Path deadFile;
	/** Lo de la muerte que toca anotar en un tick. */
	private JsonObject deathNote;
	/** Hasta cuándo no se vuelve a pedir la reaparición. */
	private long respawnAt;
	/** Bloques que quedan, contados como mucho una vez por segundo. */
	private int blocksLeft;
	private long countedAt = -20;
	private long ticks;
	private int unassigned;
	/** La asignación que se está haciendo, y su excavación; null sin trabajo. */
	private AssignedWork.Assignment working;
	private LaneController lanes;
	private MineTask mine;
	/** La excavación de la rampa, cuando lo asignado es ella en vez de un sector. */
	private RampTask ramp;
	/** La última inundación desde el jugador, y cuándo se hizo. */
	private Flood.Result walk;
	private long walked;
	/** Bloques que había al empezar. */
	private int initial;

	/** La orden del runner: el token está en un archivo. */
	OrchestratedController(Game mc, JsonObject message) {
		this(mc, message.get("server").getAsString(), token(message.get("tokenFile").getAsString()),
			Path.of(message.get("state").getAsString()));
	}

	/** El token solo vive en la conexión: no se registra ni se copia a ningún sitio. */
	OrchestratedController(Game mc, String server, String token, Path state) {
		this(mc, connect(server, token, state), System::nanoTime, state.resolveSibling(state.getFileName() + ".dead"));
	}

	private static Uplink connect(String server, String token, Path state) {
		try {
			Outbox outbox = new Outbox(state);
			return new Link(server, token, "0.1.0", outbox, System::nanoTime, Link.Timing.DEFAULT, BenchClient.LOGGER::warn);
		} catch (IOException error) {
			throw new UncheckedIOException("No se pudieron leer los pendientes", error);
		}
	}

	/** Con el enlace y el reloj puestos desde fuera: así lo usa el simulador. */
	OrchestratedController(Game mc, Uplink link, LongSupplier clock, Path deadFile) {
		Params params = mc.params();
		STILL = params.real("OrchestratedController.STILL");
		LANE_WIDTH = params.integer("OrchestratedController.LANE_WIDTH");
		SCAN_NANOS = params.longer("OrchestratedController.SCAN_NANOS");
		SCAN_CELLS = params.integer("OrchestratedController.SCAN_CELLS");
		SCAN_MARGIN = params.integer("OrchestratedController.SCAN_MARGIN");
		UNASSIGNED_TICKS = params.integer("OrchestratedController.UNASSIGNED_TICKS");
		this.mc = mc;
		this.link = link;
		this.deadFile = deadFile;
		work = new AssignedWork(link, clock);
		consume = new ConsumeTask(mc, this::status, alerts::add);
		worker.add(consume);
		if (Files.exists(deadFile)) work.restoreDead();
		safety = new SafetyTask(mc, new SafetyTask.Context(this::safeSpot, depot -> onFoot(depot.x(), Mth.floor(depot.y()), depot.z()),
			work::dead, () -> work.config() != null && (working == null || work.projectPaused()), work::paused,
			() -> !work.paused() && (consume.wants() || deposit != null && deposit.wants()),
			() -> consume.wants() && consume.priority() == Task.Priority.HEALTH,
			() -> worker.current() != null && (worker.current() == mine || worker.current() == ramp), work::alert));
		worker.add(safety);
	}

	/**
	 * El sitio en el cuarto: el libre más lejos de la puerta, y se conserva mientras nadie lo ocupe. Con uno fijo por worker,
	 * el primero podía quedarse junto a la puerta y tapar el paso al que iba al fondo. Null sin cuarto.
	 */
	private DepositTask.Depot safeSpot() {
		if (safes.isEmpty()) return null;
		if (safe != null && safes.contains(safe) && !occupied(safe)) return safe;
		DepositTask.Depot own = safes.get((int) Math.floorMod(work.workerId(), (long) safes.size()));
		List<DepositTask.Depot> free = safes.stream().filter(spot -> !occupied(spot)).toList();
		Vec3 door = free.isEmpty() ? null : door();
		// Sin ver la puerta (lejos, sin cargar), el de siempre; se vuelve a mirar en cada consulta.
		if (door == null) return free.isEmpty() || free.contains(own) ? own : free.getFirst();
		safe = free.stream().max(Comparator.comparingDouble(spot -> Math.hypot(spot.x() - door.x, spot.z() - door.z))).orElse(own);
		BenchClient.LOGGER.info("Sitio en el cuarto seguro: {} {} ({} libres de {})", safe.x(), safe.z(), free.size(), safes.size());
		return safe;
	}

	/** Hay otro jugador en ese sitio. */
	private boolean occupied(DepositTask.Depot spot) {
		return mc.level().players().stream().anyMatch(other -> !other.isSpectator()
			&& Math.hypot(other.position().x - spot.x(), other.position().z - spot.z()) < 0.7 && Math.abs(other.position().y - spot.y()) < 1);
	}

	/** La puerta del cuarto, a dos casillas o menos de alguno de sus sitios; null si no se ve. */
	private Vec3 door() {
		for (DepositTask.Depot spot : safes) {
			BlockPos at = BlockPos.containing(spot.x(), spot.y() + 0.01, spot.z());
			for (BlockPos pos : BlockPos.betweenClosed(at.offset(-2, 0, -2), at.offset(2, 0, 2))) {
				if (mc.level().getBlockState(pos).getBlock() instanceof DoorBlock) return Vec3.atBottomCenterOf(pos);
			}
		}
		return null;
	}

	/** Lo que necesita saber `ConsumeTask` para decidir. */
	private Supplies.Status status() {
		Game.Body player = mc.player();
		return new Supplies.Status(situation(), ConsumeTask.hasteTicks(player), this::blocksLeft, deposit != null && deposit.wants(),
			player.getFoodData().getFoodLevel(), player.getHealth() < player.getMaxHealth());
	}

	private Supplies.Situation situation() {
		if (deposit != null && worker.current() == deposit) return deposit.waiting() ? Supplies.Situation.IDLE : Supplies.Situation.MOVING;
		String activity;
		if (mine != null && worker.current() == mine) activity = mine.activity();
		else if (ramp != null && worker.current() == ramp) activity = ramp.activity();
		else return Supplies.Situation.IDLE;
		return switch (activity) {
			case "pica", "avanza", "recoge", "pared", "rampa" -> {
				// En la excavación, «rampa» es el viaje a un acceso.
				if (activity.equals("rampa") && ramp == null) yield Supplies.Situation.MOVING;
				yield working.verify() ? Supplies.Situation.REVIEW : Supplies.Situation.MINING;
			}
			case "repaso" -> Supplies.Situation.REVIEW;
			case "regresa", "baja" -> Supplies.Situation.MOVING;
			default -> Supplies.Situation.IDLE;
		};
	}

	private int blocksLeft() {
		if (ticks - countedAt >= 20) {
			countedAt = ticks;
			blocksLeft = lanes != null ? lanes.remaining(mc) : ramp != null ? ramp.remaining() : 0;
		}
		return blocksLeft;
	}

	@Override
	public void start(Game mc) {
		link.start();
	}

	@Override
	public void tick(Game mc) {
		ticks++;
		for (Link.Event event; (event = link.poll()) != null;) work.receive(event);
		if (work.fatal() != null) throw new IllegalStateException("El orquestador rechaza este cliente: " + work.fatal());
		Game.Body player = mc.player();
		if (work.takeReactivation()) reactivate();
		if ((mc.died() != null || player.isDeadOrDying()) && !work.dead()) die(player);
		mc.forgetDeath();
		if (player.isDeadOrDying()) {
			Trace.state(Trace.Do.ESPERA_OTRO);
			respawn(player);
			return;
		}
		mc.closeDeathScreen();
		// Una vez por segundo: el latido sale cada dos y contar las mochilas lee sus componentes.
		if (ticks % 20 == 1) link.status(vitals(player).json());
		watchServer();
		// Esperando en el cuarto se está tan quieto como sin tarea.
		boolean quiet = worker.idle() || worker.current() == safety && safety.standing();
		work.update(quiet && player.onGround() && player.getDeltaMovement().horizontalDistance() < STILL);

		// Antes de cada tick de la excavación: sin asignación vigente se suelta aquí mismo.
		AssignedWork.Assignment given = work.assignment();
		if (working != null && (elsewhere || given == null || given.id() != working.id())) drop();
		applySites();
		// De camino al cuarto no se planea la entrada al sector; sin camino, sí: excavar abre la salida.
		// En pausa se espera a reanudar: la entrada se decide desde donde esté entonces.
		if (given != null && working == null && !elsewhere && !work.paused() && !(safety.retreating() && worker.current() == safety)) begin(given);
		unassigned = working == null && given == null && !work.dead() ? unassigned + 1 : 0;
		// Solo con mochilas; se mira una vez por segundo.
		if (deposit != null && unassigned >= UNASSIGNED_TICKS && unassigned % 20 == 0 && deposit.carrying()) deposit.request("espera");

		if (work.paused() || work.dead()) worker.pause();
		else worker.resume();
		// En otro servidor no corre ninguna tarea: las coordenadas del proyecto no valen ahí.
		if (!elsewhere) {
			worker.observe();
			worker.tick();
		}
		// Sin ninguna tarea al mando; con una, apunta ella.
		if (elsewhere || worker.current() == null) {
			if (elsewhere || work.paused() || work.dead()) Trace.state(Trace.Do.ESPERA_OTRO);
			else if (working == null) Trace.state(Trace.Do.ESPERA_SECTOR);
		}

		if (lanes != null && lanes.finished()) {
			int left = lanes.remaining(mc);
			// El repaso solo mira: un hueco o mineral a la vista en su pared también es no estar limpio.
			work.completed(Math.max(0, initial - left), working.verify() ? left == 0 && wallsClean() : null);
			drop();
		} else if (lanes != null && work.progressDue()) {
			work.progress(Math.max(0, initial - lanes.remaining(mc)), player.getBlockX(), player.getBlockY(), player.getBlockZ());
		} else if (ramp != null && ramp.finished()) {
			work.completed(Math.max(0, initial - ramp.remaining()), working.verify() ? ramp.clean() : null);
			drop();
		} else if (ramp != null && work.progressDue()) {
			work.progress(Math.max(0, initial - ramp.remaining()), player.getBlockX(), player.getBlockY(), player.getBlockZ());
		}
		if (!elsewhere) watchSupplies(player);
		work.state(work.dead() ? "DEAD" : elsewhere ? "WAITING_FOR_OPERATOR" : switch (worker.state()) {
			case WAITING -> "WAITING_FOR_ASSIGNMENT";
			// Comer sin asignación sigue siendo esperarla.
			case MINING -> worker.current() == consume && working == null ? "WAITING_FOR_ASSIGNMENT" : "MINING";
			default -> worker.state().name();
		}, alerts.poll());
		while (!alerts.isEmpty()) work.alert(alerts.poll());
	}

	/** Al pasar a otro servidor suelta una vez lo que estuviera haciendo; al volver, sigue solo. */
	private void watchServer() {
		boolean wrong = !ServerMatch.matches(work.server(), mc.serverAddress());
		if (wrong && !elsewhere) {
			BenchClient.LOGGER.warn("El proyecto es del servidor {}: aquí no se trabaja", work.server());
			worker.halt();
			Walker.stop(mc);
			Travel.halt(mc);
		}
		elsewhere = wrong;
		if (wrongServer.report(wrong)) alerts.add("wrong_server");
	}

	/** Los avisos de pico y de depósito; los de pociones y comida salen de `ConsumeTask`. */
	private void watchSupplies(Game.Body player) {
		boolean without = Miner.exhausted(player) && (deposit == null || deposit.noSpare());
		// Sin sector que excavar no se avisa, ni se da por resuelta la causa.
		if ((!without || working != null && !working.verify()) && noPick.report(without)) alerts.add("no_pick");
		if (storageFull.report(deposit != null && deposit.storageFull())) alerts.add("storage_full");
	}

	private Vitals vitals(Game.Body player) {
		var pick = Miner.picks(player.getInventory()).stream().mapToDouble(PickChoice.Pick::durability).min();
		return new Vitals(player.getBlockX(), player.getBlockY(), player.getBlockZ(), player.getHealth(),
			player.getFoodData().getFoodLevel(), DepositTask.free(player), ConsumeTask.hasteTicks(player),
			pick.isPresent() ? pick.getAsDouble() : null, ConsumeTask.count(player, Supplies.Kind.POTION),
			ConsumeTask.count(player, Supplies.Kind.FOOD), deposit == null ? null : deposit.packFree());
	}

	/** Anota dónde y de qué, suelta el sector y deja de trabajar. */
	private void die(Game.Body player) {
		JsonObject death = new JsonObject();
		death.addProperty("cause", mc.died() == null ? "desconocida" : mc.died());
		death.addProperty("x", player.getBlockX());
		death.addProperty("y", player.getBlockY());
		death.addProperty("z", player.getBlockZ());
		BenchClient.LOGGER.warn("El worker murió y queda detenido: {}", death);
		try {
			Files.writeString(deadFile, death.toString());
		} catch (IOException error) {
			BenchClient.LOGGER.warn("No se pudo guardar la muerte", error);
		}
		worker.halt();
		if (working != null) drop();
		work.die();
		safety.died();
		deathNote = new JsonObject();
		deathNote.add("died", death);
	}

	private void respawn(Game.Body player) {
		worker.halt();
		Walker.stop(mc);
		Travel.halt(mc);
		work.state("DEAD");
		if (ticks < respawnAt) return;
		respawnAt = ticks + 40;
		player.respawn();
	}

	private void reactivate() {
		try {
			Files.deleteIfExists(deadFile);
		} catch (IOException error) {
			BenchClient.LOGGER.warn("No se pudo borrar la marca de muerte", error);
		}
		BenchClient.LOGGER.info("Reactivado por el usuario");
		deathNote = new JsonObject();
		deathNote.addProperty("reactivated", true);
	}

	private void drop() {
		if (ramp != null) {
			worker.remove(ramp);
			ramp = null;
		} else {
			worker.remove(mine);
			lanes.stop(mc);
			if (deposit != null) deposit.lanes(null);
			lanes = null;
			mine = null;
		}
		working = null;
		countedAt = ticks - 20;
		Recording.zones(true, List.of());
	}

	/** La rampa no es un sector: se baja peldaño a peldaño por fuera del área. */
	private void beginRamp(AssignedWork.Assignment given) {
		List<BlockPos> steps = rampSteps();
		if (steps.isEmpty()) throw new IllegalStateException("Asignada la rampa sin que la configuración la describa");
		AssignedWork.Box project = work.projectBox();
		BlockPos first = steps.getFirst();
		// Un paso antes del primer peldaño, sobre el terreno; si ahí no se puede estar, desde el borde del área.
		BlockPos head = steps.size() < 2 ? first.above()
			: new BlockPos(2 * first.getX() - steps.get(1).getX(), first.getY() + 1, 2 * first.getZ() - steps.get(1).getZ());
		if (!standable(head.getX() + 0.5, head.getY(), head.getZ() + 0.5)) {
			head = new BlockPos(Math.clamp(first.getX(), project.minX(), project.maxX()), first.getY() + 1,
				Math.clamp(first.getZ(), project.minZ(), project.maxZ()));
		}
		ramp = new RampTask(mc, steps, head, given.verify(), () -> pace.allow(work.maxBlocksPerSecond(), mc.nanoTime()));
		ramp.wantsStone(() -> !flag("stoneReached"));
		AssignedWork.Box r = given.box();
		Recording.zones(true, List.of(new int[] {r.minX(), r.minY(), r.minZ(), r.maxX(), r.maxY(), r.maxZ()}));
		working = given;
		initial = ramp.remaining();
		worker.add(ramp);
	}

	private void begin(AssignedWork.Assignment given) {
		if (given.ramp()) {
			beginRamp(given);
			return;
		}
		AssignedWork.Box b = given.box();
		AssignedWork.Box project = work.projectBox();
		Recording.zones(true, List.of(new int[] {b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()}));
		Area area = new Area(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
		Area team = new Area(project.minX(), project.minY(), project.minZ(), project.maxX(), project.maxY(), project.maxZ());

		Game.Body player = mc.player();
		boolean inside = player.getX() >= area.minX() && player.getX() < area.maxX() + 1
			&& player.getZ() >= area.minZ() && player.getZ() < area.maxZ() + 1;
		boolean above = player.getY() > area.maxY() + 0.5;
		// Desde arriba: por un pozo, nuevo o a medio abrir, o, si el sector ya tiene hueco, dejándose caer hasta su suelo.
		LanePlan.Slice pit = LanePlan.single(area, LANE_WIDTH, 1, true);
		int rock = area.maxY();
		while (rock >= area.minY() && !solid(BlockPos.containing(pit.entryX(), rock, pit.entryZ()))) rock--;
		boolean dig = above && rock >= area.minY() && walkable(project, area, pit);
		boolean drop = above && !dig && standable(pit.entryX(), area.minY(), pit.entryZ());
		Side side = null;
		// Lo que contestó `onFoot` a cada lado que se le preguntó; volver a preguntar podría rehacer la inundación.
		Map<Side, Boolean> walked = Decisions.on() ? new HashMap<>() : null;
		Flood.Result seen = null;
		// Se viene de abajo o de fuera (el depósito, el final de la rampa): se mira por dónde se llega.
		boolean below = !above && (!inside || player.getY() < area.minY() - 0.5);
		if (below) {
			Flood.Result found = scan();
			seen = found;
			side = sides(area, LANE_WIDTH).stream()
				.filter(s -> standable(s.x, area.minY(), s.z) && reach(found, s.x, area.minY(), s.z) == Flood.Reach.YES)
				.min(Comparator.comparingDouble(s -> Math.hypot(s.x - player.getX(), s.z - player.getZ()))).orElse(null);
			// Sin ningún lado, la boca del pozo, por arriba.
			dig = side == null && rock >= area.minY() && reach(found, pit.entryX(), area.maxY() + 1, pit.entryZ()) == Flood.Reach.YES;
		}
		if (below ? side == null && !dig : above && !dig && !drop) {
			// Primero los que se alcanzan andando; si no hay ninguno, el más cercano.
			side = sides(area, LANE_WIDTH).stream().filter(s -> standable(s.x, area.minY(), s.z))
				.min(Comparator.<Side, Boolean>comparing(s -> {
						boolean foot = onFoot(s.x, area.minY(), s.z);
						if (walked != null) walked.put(s, foot);
						return !foot;
					})
					.thenComparingDouble(s -> Math.hypot(s.x - player.getX(), s.z - player.getZ())))
				.orElseThrow(() -> new IllegalStateException("No hay desde dónde entrar al sector " + given.ix() + "," + given.iz()
					+ " del piso " + (given.layer() + 1) + ", jugador en " + player.position()));
		}
		if (Decisions.on()) noteEntry(area, side, walked, seen, above, dig, drop);
		LanePlan.Slice slice = LanePlan.single(area, LANE_WIDTH, side == null ? 1 : side.forward, side == null || side.leftToRight);
		lanes = new LaneController(mc.params(), area, List.of(slice), team, 1, 0, index -> {}, index -> {}, index -> {});
		lanes.assigned(given.verify(), () -> pace.allow(work.maxBlocksPerSecond(), mc.nanoTime()));
		lanes.wantsStone(() -> !flag("stoneReached"));
		working = given;
		if (!given.verify() && repairWalls()) lanes.walls(new Walls(cube(b), cube(project), openings()));
		initial = lanes.remaining(mc);
		mine = new MineTask(mc, lanes);
		Integer fall = above || below && rock < area.maxY() ? area.maxY() - area.minY() + 1 : null;
		if (side != null) {
			mine.startAt(side.x, area.minY(), side.z, fall);
		} else if (drop) {
			mine.startAt(slice.entryX(), area.minY(), slice.entryZ(), fall);
		} else if (dig) {
			// Hasta lo más alto que quede en la casilla donde se abre el pozo.
			mine.startAt(slice.entryX(), rock + 1, slice.entryZ(), rock < area.maxY() ? fall : null);
		}
		worker.add(mine);
		// Lo que caiga en el peldaño de la rampa pegado al sector, a la altura de su suelo, se recoge asomándose.
		lanes.openings(rampSteps().stream().filter(p -> p.getY() == area.minY() && beside(area, p)).toList());
		// Y lo que quede en los accesos, a cualquier altura de este piso, yendo a por ello al final.
		lanes.accesses(openings().stream().filter(a -> a.maxY() >= area.minY() && a.minY() <= area.maxY()
			&& a.maxX() >= area.minX() - 2 && a.minX() <= area.maxX() + 2 && a.maxZ() >= area.minZ() - 2 && a.minZ() <= area.maxZ() + 2).toList());
		if (deposit != null) {
			deposit.lanes(lanes);
			lanes.afterSector(this::sectorDone);
		}
	}

	/** Para la grabación: por dónde se entra al sector; sin lado, por el pozo o dejándose caer. */
	private void noteEntry(Area area, Side chosen, Map<Side, Boolean> walked, Flood.Result seen, boolean above, boolean dig, boolean drop) {
		Game.Body player = mc.player();
		Decisions.Builder decision = Decisions.of("carril", "lado-andando-y-cercano@1").slot("entrada")
			.from(player.getX(), player.getY(), player.getZ()).en("arriba", above).en("pozo", dig).en("caida", drop)
			.en("sector", new int[] {area.minX(), area.minY(), area.minZ(), area.maxX(), area.maxY(), area.maxZ()});
		int order = 0;
		for (Side each : sides(area, LANE_WIDTH)) {
			boolean stands = standable(each.x, area.minY(), each.z);
			Boolean foot = walked.get(each);
			if (seen != null && stands) foot = reach(seen, each.x, area.minY(), each.z) == Flood.Reach.YES;
			Decisions.Candidate candidate = decision.candidate().id("p", new double[] {each.x, area.minY(), each.z})
				.with("sentido", each.forward).with("andando", foot)
				.score(Boolean.FALSE.equals(foot) ? 1 : 0, Math.hypot(each.x - player.getX(), each.z - player.getZ()), order++);
			if (each.equals(chosen)) decision.chose(candidate);
			else if (chosen == null) candidate.discard(stands ? "se entra por arriba" : "sin suelo");
			else if (!stands) candidate.discard("sin suelo");
			else if (seen != null && !foot) candidate.discard("no se llega");
		}
		if (chosen == null) decision.none(dig ? "pozo" : drop ? "caída" : "sin lado");
		decision.commit();
	}

	private boolean repairWalls() {
		return flag("repairWalls");
	}

	/** Un sí o no de la configuración vigente; sin él, no. */
	private boolean flag(String name) {
		JsonElement value = work.config().get(name);
		return value != null && value.getAsBoolean();
	}

	/** Accesos del proyecto y la rampa, con sus apoyos: ahí no se saca ni se tapa. */
	private List<Walls.Cube> openings() {
		List<Walls.Cube> found = new ArrayList<>();
		for (BlockPos step : rampSteps()) {
			found.add(new Walls.Cube(step.getX(), step.getY() - 1, step.getZ(), step.getX(), step.getY() + 2, step.getZ()));
		}
		JsonElement list = work.config().get("openings");
		if (list == null) return found;
		for (JsonElement entry : list.getAsJsonArray()) {
			BlockPos min = position(entry.getAsJsonObject().getAsJsonObject("min"));
			BlockPos max = position(entry.getAsJsonObject().getAsJsonObject("max"));
			found.add(new Walls.Cube(min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ()));
		}
		return found;
	}

	/** Los peldaños de la rampa, de arriba abajo; vacío si el proyecto no la pide. */
	private List<BlockPos> rampSteps() {
		JsonElement list = work.config().get("ramp");
		if (list == null) return List.of();
		return list.getAsJsonArray().asList().stream().map(step -> position(step.getAsJsonObject())).toList();
	}

	/** Pegada por un lado al área, sin ser una esquina. */
	private static boolean beside(Area area, BlockPos p) {
		boolean alongX = p.getX() >= area.minX() && p.getX() <= area.maxX();
		boolean alongZ = p.getZ() >= area.minZ() && p.getZ() <= area.maxZ();
		return alongX && (p.getZ() == area.minZ() - 1 || p.getZ() == area.maxZ() + 1)
			|| alongZ && (p.getX() == area.minX() - 1 || p.getX() == area.maxX() + 1);
	}

	private boolean wallsClean() {
		if (!repairWalls()) return true;
		List<Walls.Pos> surface = Walls.surface(cube(working.box()), cube(work.projectBox()), openings());
		return Walls.pending(p -> WallRepair.cell(mc, p), surface) == null;
	}

	private static Walls.Cube cube(AssignedWork.Box b) {
		return new Walls.Cube(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
	}

	/**
	 * Se llega andando por encima del piso hasta la boca del pozo. Solo se comprueba estando justo a esa altura;
	 * desde más arriba se supone que sí.
	 */
	private boolean walkable(AssignedWork.Box project, Area area, LanePlan.Slice pit) {
		Game.Body player = mc.player();
		int level = area.maxY() + 1;
		if (Mth.floor(player.getY() + 0.01) != level) return true;
		int goalX = Mth.floor(pit.entryX());
		int goalZ = Mth.floor(pit.entryZ());
		// La boca puede estar ya abierta: vale llegar a su lado.
		Flood.Result found = scan();
		for (int[] side : new int[][] {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
			if (found.to(goalX + side[0], level, goalZ + side[1]) != Flood.Reach.NO) return true;
		}
		return false;
	}

	/** Se llega andando, subiendo o bajando; si no se puede saber, se supone que sí. */
	private boolean onFoot(double x, int level, double z) {
		Flood.Result found = walk != null && mc.nanoTime() - walked < SCAN_NANOS ? walk : scan();
		return reach(found, x, level, z) != Flood.Reach.NO;
	}

	private Flood.Result scan() {
		Game.Body player = mc.player();
		walked = mc.nanoTime();
		Walls.Cube around = around(player);
		return walk = Flood.from(player.getBlockX(), Mth.floor(player.getY() + 0.01), player.getBlockZ(), SCAN_CELLS, new Flood.Terrain() {
			@Override
			public boolean loaded(int x, int z) {
				return mc.level().hasChunkAt(new BlockPos(x, player.getBlockY(), z));
			}

			@Override
			public boolean open(int x, int y, int z) {
				// Lo de fuera de la zona de trabajo cuenta como pared: por ahí no hay camino que interese.
				return x >= around.minX() && x <= around.maxX() && z >= around.minZ() && z <= around.maxZ()
					&& passable(new BlockPos(x, y, z));
			}
		});
	}

	/** Proyecto, rampa, cofres y jugador, con margen. Solo cuentan X y Z. */
	private Walls.Cube around(Game.Body player) {
		AssignedWork.Box project = work.projectBox();
		List<BlockPos> points = new ArrayList<>(rampSteps());
		points.add(new BlockPos(project.minX(), 0, project.minZ()));
		points.add(new BlockPos(project.maxX(), 0, project.maxZ()));
		points.add(player.blockPosition());
		for (DepositTask.Depot depot : depots) points.add(depot.chest());
		if (table != null) points.add(table.chest());
		for (DepositTask.Depot chest : tools) points.add(chest.chest());
		for (DepositTask.Depot chest : potions) points.add(chest.chest());
		for (DepositTask.Depot chest : food) points.add(chest.chest());
		for (DepositTask.Depot spot : safes) points.add(spot.chest());
		int minX = Integer.MAX_VALUE;
		int minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int maxZ = Integer.MIN_VALUE;
		for (BlockPos p : points) {
			minX = Math.min(minX, p.getX());
			maxX = Math.max(maxX, p.getX());
			minZ = Math.min(minZ, p.getZ());
			maxZ = Math.max(maxZ, p.getZ());
		}
		return new Walls.Cube(minX - SCAN_MARGIN, 0, minZ - SCAN_MARGIN, maxX + SCAN_MARGIN, 0, maxZ + SCAN_MARGIN);
	}

	private Flood.Reach reach(Flood.Result found, double x, int level, double z) {
		return found.to(Mth.floor(x), level, Mth.floor(z));
	}

	/** Los cuatro puntos pegados al sector desde los que se puede empezar a picarlo. */
	static List<Side> sides(Area area, int LANE_WIDTH) {
		double first = Math.floor(area.minX() + LANE_WIDTH / 2.0) + 0.5;
		return List.of(
			new Side(area.minX() - 0.5, area.minZ() + 1.5, 1, true),
			new Side(area.maxX() + 1.5, area.minZ() + 1.5, 1, false),
			new Side(first, area.minZ() - 1.5, 1, true),
			new Side(first, area.maxZ() + 2.5, -1, true));
	}

	private boolean standable(double x, int floor, double z) {
		BlockPos feet = BlockPos.containing(x, floor, z);
		return mc.level().hasChunkAt(feet) && solid(feet.below()) && !solid(feet) && !solid(feet.above());
	}

	/** Una puerta de madera o de valla cerrada también se cruza: Baritone la abre. */
	private boolean passable(BlockPos pos) {
		BlockState state = mc.level().getBlockState(pos);
		return state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand() || state.getBlock() instanceof FenceGateBlock
			|| !solid(pos);
	}

	private boolean solid(BlockPos pos) {
		return !mc.level().getBlockState(pos).getCollisionShape(mc.level().blocks(), pos).isEmpty();
	}

	/**
	 * El cuarto seguro, el depósito y los accesos salen de la configuración, que llega con la bienvenida y puede cambiar
	 * en pausa. Se rehacen solo si cambian y cuando ninguna tarea que los use tiene el control; lo que se lleva encima
	 * sigue en el inventario.
	 */
	private void applySites() {
		if (work.config() == null) return;
		JsonElement storage = work.config().get("storage");
		JsonElement openings = work.config().get("openings");
		if (Objects.equals(storage, builtStorage) && Objects.equals(openings, builtOpenings)) return;
		Task current = worker.current();
		if (current != null && (current == deposit || current == mine || current == ramp)) return;
		// La excavación guarda los accesos al empezar: con otros, se empieza de nuevo.
		if (working != null && !Objects.equals(openings, builtOpenings)) drop();
		builtOpenings = openings;
		walk = null;
		if (Objects.equals(storage, builtStorage)) return;
		builtStorage = storage;
		recordSites();

		String pending = deposit == null ? null : deposit.pending();
		if (deposit != null) worker.remove(deposit);
		deposit = null;
		table = null;
		tools.clear();
		potions.clear();
		food.clear();
		List<DepositTask.Depot> found = new ArrayList<>();
		List<DepositTask.Depot> spots = new ArrayList<>();
		for (JsonElement entry : storage.getAsJsonArray()) {
			JsonObject site = entry.getAsJsonObject();
			BlockPos chest = position(site.getAsJsonObject("chest"));
			BlockPos stand = position(site.getAsJsonObject("stand"));
			ChestChoice.Category category = switch (site.get("category").getAsString()) {
				case "valuables" -> ChestChoice.Category.VALUABLES;
				case "lava" -> ChestChoice.Category.LAVA;
				default -> ChestChoice.Category.STONE;
			};
			// Del cuarto seguro, el cofre no importa: solo dónde pararse.
			boolean safe = site.get("category").getAsString().equals("safe");
			DepositTask.Depot depot = new DepositTask.Depot(safe ? stand : chest, stand.getX() + 0.5, stand.getY(),
				stand.getZ() + 0.5, category);
			switch (site.get("category").getAsString()) {
				case "stone", "valuables", "lava" -> found.add(depot);
				case "crafting" -> table = depot;
				case "tools" -> tools.add(depot);
				case "potions" -> potions.add(depot);
				case "food" -> food.add(depot);
				case "safe" -> spots.add(depot);
				default -> {}
			}
		}
		safes = spots;
		depots = found;
		consume.stocked(Supplies.Kind.POTION, !potions.isEmpty());
		consume.stocked(Supplies.Kind.FOOD, !food.isEmpty());
		if (found.isEmpty() && tools.isEmpty() && potions.isEmpty() && food.isEmpty()) return;
		// La cuota se lee en cada consulta: la configuración cambia en marcha.
		deposit = new DepositTask(mc, lanes, depots, kind -> flag(kind == Deposit.Kind.STONE ? "stoneReached" : "cobbleReached"));
		deposit.onDelivered(work::deposited);
		deposit.table(table);
		deposit.tools(tools);
		deposit.supplies(potions, food);
		deposit.onFoot(depot -> onFoot(depot.x(), Mth.floor(depot.y()), depot.z()));
		if (pending != null) deposit.request(pending);
		if (lanes != null) lanes.afterSector(this::sectorDone);
		worker.add(deposit);
	}

	/** Para la grabación: los cofres, sus puestos y los accesos. */
	private void recordSites() {
		if (!Recording.on()) return;
		List<int[]> boxes = new ArrayList<>();
		for (JsonElement entry : work.config().get("storage").getAsJsonArray()) {
			BlockPos chest = position(entry.getAsJsonObject().getAsJsonObject("chest"));
			BlockPos stand = position(entry.getAsJsonObject().getAsJsonObject("stand"));
			boxes.add(new int[] {Math.min(chest.getX(), stand.getX()), Math.min(chest.getY(), stand.getY()), Math.min(chest.getZ(), stand.getZ()),
				Math.max(chest.getX(), stand.getX()), Math.max(chest.getY(), stand.getY()), Math.max(chest.getZ(), stand.getZ())});
		}
		for (Walls.Cube cube : openings()) boxes.add(new int[] {cube.minX(), cube.minY(), cube.minZ(), cube.maxX(), cube.maxY(), cube.maxZ()});
		Recording.zones(false, boxes);
	}

	/** Al terminar un sector se pasa por el depósito, si en ese momento hay. */
	private void sectorDone() {
		if (deposit != null) deposit.request("sector");
	}

	private static String token(String file) {
		try {
			return Files.readString(Path.of(file)).strip();
		} catch (IOException error) {
			throw new UncheckedIOException("No se pudo leer el token", error);
		}
	}

	private static BlockPos position(JsonObject p) {
		return new BlockPos(p.get("x").getAsInt(), p.get("y").getAsInt(), p.get("z").getAsInt());
	}

	@Override
	public String activity(Game mc) {
		if (mine != null && worker.current() == mine) return mine.activity();
		if (ramp != null && worker.current() == ramp) return ramp.activity();
		if (deposit != null && worker.current() == deposit) return "deposito";
		if (worker.current() == consume) return consume.activity();
		if (work.dead()) return "muerto";
		if (worker.current() == safety) return safety.retreating() ? "retirada" : "en el cuarto";
		return work.paused() ? "pausa" : "sin objetivo";
	}

	@Override
	public String task() {
		Task current = worker.current();
		return current == null ? null : current.getClass().getSimpleName();
	}

	@Override
	public String state() {
		return worker.state().name();
	}

	@Override
	public void annotate(JsonObject tick) {
		if (working != null) tick.addProperty("assignment", working.id());
		JsonObject note = deposit == null ? null : deposit.takeNote();
		if (note != null) tick.add("deposit", note);
		JsonObject safe = deathNote != null ? deathNote : safety.takeNote();
		deathNote = null;
		if (safe != null) tick.add("safety", safe);
		// El banco juzga la reacción y las roturas con el reloj del servidor.
		if (safe != null || safety.retreating()) tick.addProperty("ms", mc.millis());
		if (!consume.active()) return;
		// El banco juzga con la hora de las roturas del servidor: hace falta el mismo reloj.
		tick.addProperty("ms", mc.millis());
		tick.addProperty("food", mc.player().getFoodData().getFoodLevel());
		tick.addProperty("health", mc.player().getHealth());
		JsonObject consumed = consume.takeNote();
		if (consumed != null) tick.add("consume", consumed);
	}

	/** Solo con un sector asignado para excavar: en un repaso no hay nada que picar. */
	@Override
	public Boolean reach(Game mc) {
		return lanes != null && working != null && !working.verify() ? lanes.reach(mc) : null;
	}

	@Override
	public int abandoned() {
		return lanes == null ? 0 : lanes.abandoned();
	}

	@Override
	public void stop(Game mc) {
		// Al soltar por una desconexión ya no hay jugador: solo quedan las teclas.
		if (mc.player() == null || mc.gameMode() == null) Walker.stop(mc);
		else {
			if (lanes != null) lanes.stop(mc);
			consume.release();
			safety.release();
			if (ramp != null) ramp.release();
			Walker.stop(mc);
			Travel.halt(mc);
			if (deposit != null) deposit.close();
		}
		// Sin despedida: si no vuelve, el plazo de su sector vence solo.
		link.close();
	}
}
