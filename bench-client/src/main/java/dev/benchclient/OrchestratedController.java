package dev.benchclient;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.core.AssignedWork;
import dev.benchclient.core.ChestChoice;
import dev.benchclient.core.Flood;
import dev.benchclient.core.Link;
import dev.benchclient.core.Outbox;
import dev.benchclient.core.Pace;
import dev.benchclient.core.Walls;
import dev.benchclient.core.Worker;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;

/**
 * El worker que obedece al orquestador: excava o repasa el sector asignado y, sin asignación vigente, no rompe
 * nada. Ver docs/12-mod-y-orquestador.md.
 */
final class OrchestratedController implements Controller {
	/** Como en `WorkerController`: por debajo, el jugador está parado. */
	private static final double STILL = 0.003;
	private static final int LANE_WIDTH = 3;

	/** Desde dónde se entra a un sector ya bajado y en qué sentido se recorre. */
	private record Side(double x, double z, int forward, boolean leftToRight) {}

	private final Minecraft mc = Minecraft.getInstance();
	private final Link link;
	private final AssignedWork work;
	private final Worker worker = new Worker();
	private final Pace pace = new Pace();
	/** Null sin cofres en la configuración. */
	private DepositTask deposit;
	private List<DepositTask.Depot> depots = List.of();
	/** La asignación que se está haciendo, y su excavación; null sin trabajo. */
	private AssignedWork.Assignment working;
	private LaneController lanes;
	private MineTask mine;
	/** Bloques que había al empezar. */
	private int initial;

	OrchestratedController(JsonObject message) {
		try {
			// El token solo vive en la conexión: no se registra ni se copia a ningún sitio.
			String token = Files.readString(Path.of(message.get("tokenFile").getAsString())).strip();
			Outbox outbox = new Outbox(Path.of(message.get("state").getAsString()));
			link = new Link(message.get("server").getAsString(), token, "0.1.0", outbox, System::nanoTime,
				Link.Timing.DEFAULT, BenchClient.LOGGER::warn);
		} catch (IOException error) {
			throw new UncheckedIOException("No se pudo leer el token o los pendientes", error);
		}
		work = new AssignedWork(link, System::nanoTime);
	}

	@Override
	public void start(Minecraft mc) {
		link.start();
	}

	@Override
	public void tick(Minecraft mc) {
		for (Link.Event event; (event = link.poll()) != null;) work.receive(event);
		if (work.fatal() != null) throw new IllegalStateException("El orquestador rechaza este cliente: " + work.fatal());
		LocalPlayer player = mc.player;
		work.update(worker.idle() && player.onGround() && player.getDeltaMovement().horizontalDistance() < STILL);

		// Antes de cada tick de la excavación: sin asignación vigente se suelta aquí mismo.
		AssignedWork.Assignment given = work.assignment();
		if (working != null && (given == null || given.id() != working.id())) drop();
		if (given != null && working == null) begin(given);
		addDeposit();

		if (work.paused()) worker.pause();
		else worker.resume();
		worker.observe();
		worker.tick();

		if (lanes != null && lanes.finished()) {
			int left = lanes.remaining(mc);
			// El repaso solo mira: un hueco o mineral a la vista en su pared también es no estar limpio.
			work.completed(Math.max(0, initial - left), working.verify() ? left == 0 && wallsClean() : null);
			drop();
		} else if (lanes != null && work.progressDue()) {
			work.progress(Math.max(0, initial - lanes.remaining(mc)), player.getBlockX(), player.getBlockY(), player.getBlockZ());
		}
		work.state(switch (worker.state()) {
			case WAITING -> "WAITING_FOR_ASSIGNMENT";
			default -> worker.state().name();
		});
	}

	private void drop() {
		worker.remove(mine);
		lanes.stop(mc);
		if (deposit != null) deposit.lanes(null);
		working = null;
		lanes = null;
		mine = null;
	}

	private void begin(AssignedWork.Assignment given) {
		AssignedWork.Box b = given.box();
		AssignedWork.Box project = work.projectBox();
		Area area = new Area(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
		Area team = new Area(project.minX(), project.minY(), project.minZ(), project.maxX(), project.maxY(), project.maxZ());

		LocalPlayer player = mc.player;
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
		if (above ? !dig && !drop : !inside) {
			// Primero los que se alcanzan andando; si no hay ninguno, el más cercano.
			side = sides(area).stream().filter(s -> standable(s.x, area.minY(), s.z))
				.min(Comparator.<Side, Boolean>comparing(s -> !onFoot(s.x, area.minY(), s.z))
					.thenComparingDouble(s -> Math.hypot(s.x - player.getX(), s.z - player.getZ())))
				.orElseThrow(() -> new IllegalStateException("No hay desde dónde entrar al sector " + given.ix() + "," + given.iz()
					+ " del piso " + (given.layer() + 1) + ", jugador en " + player.position()));
		}
		LanePlan.Slice slice = LanePlan.single(area, LANE_WIDTH, side == null ? 1 : side.forward, side == null || side.leftToRight);
		lanes = new LaneController(area, List.of(slice), team, 1, 0, index -> {}, index -> {}, index -> {});
		lanes.assigned(given.verify(), () -> pace.allow(work.maxBlocksPerSecond(), System.nanoTime()));
		working = given;
		if (!given.verify() && repairWalls()) lanes.walls(new Walls(cube(b), cube(project), openings()));
		initial = lanes.remaining(mc);
		mine = new MineTask(mc, lanes);
		Integer fall = above ? area.maxY() - area.minY() + 1 : null;
		if (side != null) {
			mine.startAt(side.x, area.minY(), side.z, fall);
		} else if (drop) {
			mine.startAt(slice.entryX(), area.minY(), slice.entryZ(), fall);
		} else if (dig) {
			// Hasta lo más alto que quede en la casilla donde se abre el pozo.
			mine.startAt(slice.entryX(), rock + 1, slice.entryZ(), rock < area.maxY() ? fall : null);
		}
		worker.add(mine);
		if (deposit != null) {
			deposit.lanes(lanes);
			lanes.afterSector(() -> deposit.request("sector"));
		}
	}

	private boolean repairWalls() {
		JsonElement value = work.config().get("repairWalls");
		return value != null && value.getAsBoolean();
	}

	/** Accesos del proyecto: ahí no se saca ni se tapa. */
	private List<Walls.Cube> openings() {
		JsonElement list = work.config().get("openings");
		if (list == null) return List.of();
		return list.getAsJsonArray().asList().stream().map(JsonElement::getAsJsonObject).map(box -> {
			BlockPos min = position(box.getAsJsonObject("min"));
			BlockPos max = position(box.getAsJsonObject("max"));
			return new Walls.Cube(min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ());
		}).toList();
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
		LocalPlayer player = mc.player;
		int level = area.maxY() + 1;
		if (Mth.floor(player.getY() + 0.01) != level) return true;
		int goalX = Mth.floor(pit.entryX());
		int goalZ = Mth.floor(pit.entryZ());
		// La boca puede estar ya abierta.
		return Flood.reaches(project.minX(), project.minZ(), project.maxX(), project.maxZ(), player.getBlockX(), player.getBlockZ(),
			goalX, goalZ, (x, z) -> x == goalX && z == goalZ || standable(x + 0.5, level, z + 0.5));
	}

	/**
	 * Se llega andando por casillas pisables, estando el jugador a esa altura; si está a otra no se puede saber y se
	 * supone que sí. La caja cubre el área, los cofres y el jugador, para incluir el nicho del depósito.
	 */
	private boolean onFoot(double x, int level, double z) {
		LocalPlayer player = mc.player;
		if (Mth.floor(player.getY() + 0.01) != level) return true;
		AssignedWork.Box project = work.projectBox();
		int minX = Math.min(project.minX(), player.getBlockX());
		int maxX = Math.max(project.maxX(), player.getBlockX());
		int minZ = Math.min(project.minZ(), player.getBlockZ());
		int maxZ = Math.max(project.maxZ(), player.getBlockZ());
		for (DepositTask.Depot depot : depots) {
			minX = Math.min(minX, Mth.floor(depot.x()));
			maxX = Math.max(maxX, Mth.floor(depot.x()));
			minZ = Math.min(minZ, Mth.floor(depot.z()));
			maxZ = Math.max(maxZ, Mth.floor(depot.z()));
		}
		return Flood.reaches(minX - 2, minZ - 2, maxX + 2, maxZ + 2, player.getBlockX(), player.getBlockZ(),
			Mth.floor(x), Mth.floor(z), (cx, cz) -> standable(cx + 0.5, level, cz + 0.5));
	}

	/** Los cuatro puntos pegados al sector desde los que se puede empezar a picarlo. */
	private static List<Side> sides(Area area) {
		double first = Math.floor(area.minX() + LANE_WIDTH / 2.0) + 0.5;
		return List.of(
			new Side(area.minX() - 0.5, area.minZ() + 1.5, 1, true),
			new Side(area.maxX() + 1.5, area.minZ() + 1.5, 1, false),
			new Side(first, area.minZ() - 1.5, 1, true),
			new Side(first, area.maxZ() + 2.5, -1, true));
	}

	private boolean standable(double x, int floor, double z) {
		BlockPos feet = BlockPos.containing(x, floor, z);
		return mc.level.hasChunkAt(feet) && solid(feet.below()) && !solid(feet) && !solid(feet.above());
	}

	private boolean solid(BlockPos pos) {
		return !mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty();
	}

	/** El depósito sale de la configuración, que llega con la bienvenida. */
	private void addDeposit() {
		if (deposit != null || work.config() == null) return;
		List<DepositTask.Depot> found = new ArrayList<>();
		for (JsonElement entry : work.config().getAsJsonArray("storage")) {
			JsonObject storage = entry.getAsJsonObject();
			ChestChoice.Category category = switch (storage.get("category").getAsString()) {
				case "stone" -> ChestChoice.Category.STONE;
				case "valuables" -> ChestChoice.Category.VALUABLES;
				default -> null;
			};
			if (category == null) continue;
			BlockPos chest = position(storage.getAsJsonObject("chest"));
			BlockPos stand = position(storage.getAsJsonObject("stand"));
			found.add(new DepositTask.Depot(chest, stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, category));
		}
		if (found.isEmpty()) return;
		depots = found;
		deposit = new DepositTask(mc, lanes, depots);
		deposit.onDelivered(work::deposited);
		deposit.onFoot(depot -> onFoot(depot.x(), Mth.floor(depot.y()), depot.z()));
		if (lanes != null) lanes.afterSector(() -> deposit.request("sector"));
		worker.add(deposit);
	}

	private static BlockPos position(JsonObject p) {
		return new BlockPos(p.get("x").getAsInt(), p.get("y").getAsInt(), p.get("z").getAsInt());
	}

	@Override
	public String activity(Minecraft mc) {
		if (mine != null && worker.current() == mine) return mine.activity();
		if (deposit != null && worker.current() == deposit) return "deposito";
		return work.paused() ? "pausa" : "sin objetivo";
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
	}

	@Override
	public int abandoned() {
		return lanes == null ? 0 : lanes.abandoned();
	}

	@Override
	public void stop(Minecraft mc) {
		if (lanes != null) lanes.stop(mc);
		if (mc.player != null) {
			Walker.stop(mc);
			Travel.halt(mc);
			if (deposit != null) deposit.close();
		}
		// Sin despedida: si no vuelve, el plazo de su sector vence solo.
		link.close();
	}
}
