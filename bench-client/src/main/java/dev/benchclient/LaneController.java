package dev.benchclient;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Controlador propio: despeja carriles rectos girando y rompiendo en el mismo tick. Ver docs/03-diseno-controlador.md. */
final class LaneController implements Controller {
	/** Al aterrizar, cliente y servidor pueden discrepar un tick sobre si el jugador toca el suelo. */
	private static final int GROUNDED_TICKS = 2;
	/** Distancia que se mantiene entre el jugador y el primer bloque pendiente. */
	private static final double STANDOFF = 1.1;
	/** Cuánto se mira hacia atrás y hacia delante, en bloques. */
	private static final int LOOK_BEHIND = 4;
	private static final int LOOK_AHEAD = 5;
	/** Un rechazo del servidor llega un viaje de red después: se vigila lo roto durante este tiempo. */
	private static final int WATCH_TICKS = 60;

	/** El juego recoge a unos 1,4 bloques por eje; más cerca que esto, el objeto ya viene de camino. */
	private static final double PICKUP = 1.2;
	/** Cuánto se puede retroceder a por un objeto sin perder de alcance el frente. */
	private static final double MAX_BACKTRACK = 2;
	/** Cuánto más allá del borde del carril se recoge mientras se rompe, y cuánto por delante del punto de avance. */
	private static final double SIDE_REACH = 2;
	private static final double MAX_AHEAD = 2;
	/** Un objeto que no se deja recoger en este tiempo se abandona. */
	private static final int GIVE_UP_TICKS = 100;
	/** Desaparecen a los 6000 ticks: con esta edad ya no se puede esperar al repaso del final de la pasada. */
	private static final int OLD_ITEM_TICKS = 3600;

	private record Broken(BlockPos pos, int tick) {}

	private final Miner miner;
	private final List<LanePlan.Slice> slices;
	private final ArrayDeque<Broken> recent = new ArrayDeque<>();
	private final Map<Integer, Integer> chased = new HashMap<>();
	private final Area area;
	private int slice;
	/** −1 mientras baja a la pasada. */
	private int segment = -1;
	private int tick;
	private int grounded;
	/** Carril terminado: solo falta recoger lo que quedó en el suelo. */
	private boolean cleaning;
	private String activity = "sin objetivo";
	private boolean finished;

	LaneController(Area area, int width, int height) {
		this.area = area;
		miner = new Miner(area);
		slices = LanePlan.of(area, width, height);
	}

	@Override
	public void start(Minecraft mc) {
		// Ya estaba quieto en el suelo cuando empezó la ventana.
		grounded = GROUNDED_TICKS;
	}

	@Override
	public void tick(Minecraft mc) {
		LocalPlayer player = mc.player;
		tick++;
		grounded = player.onGround() ? grounded + 1 : 0;
		activity = "sin objetivo";
		Walker.stop(mc);
		if (grounded < GROUNDED_TICKS) return;
		while (!recent.isEmpty() && tick - recent.peek().tick > WATCH_TICKS) recent.poll();

		if (miner.busy()) {
			activity = "pica";
			miner.resume(mc);
			return;
		}
		BlockPos returned = returned(mc);
		if (returned != null) {
			BlockHitResult hit = Miner.aim(player, returned);
			if (hit != null) strike(mc, hit);
			else walk(mc, returned.getX() + 0.5, returned.getZ() + 0.5);
			return;
		}
		if (slice >= slices.size()) {
			// Solo termina cuando ya no puede llegar ningún rechazo.
			activity = "comprueba";
			ItemEntity left = item(mc, area, null, 0, 0);
			if (left != null) fetch(mc, left);
			else finished = recent.isEmpty();
			return;
		}
		if (segment < 0) descend(mc, slices.get(slice));
		else advance(mc, slices.get(slice).segments().get(segment));
	}

	/** Algo que se rompió hace poco y vuelve a estar: el servidor lo rechazó o puso un mineral. */
	private BlockPos returned(Minecraft mc) {
		Vec3 eye = mc.player.getEyePosition();
		return recent.stream().map(Broken::pos).filter(pos -> !mc.level.getBlockState(pos).isAir())
			.min(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(eye))).orElse(null);
	}

	private void descend(Minecraft mc, LanePlan.Slice target) {
		LocalPlayer player = mc.player;
		if (player.getY() < target.floorY() + 0.01) {
			segment = 0;
			advance(mc, target.segments().getFirst());
			return;
		}
		activity = "baja";
		if (Math.hypot(player.getX() - target.entryX(), player.getZ() - target.entryZ()) > 0.15) {
			walk(mc, target.entryX(), target.entryZ());
			return;
		}
		BlockHitResult hit = Miner.aim(player, player.blockPosition().below());
		if (hit != null) strike(mc, hit);
	}

	private void advance(Minecraft mc, LanePlan.Segment lane) {
		LocalPlayer player = mc.player;
		double position = lane.along(player.getX(), player.getZ());
		// Por capas desde la más cercana y de arriba abajo: nada queda atrás y lo de abajo se ve antes.
		List<BlockPos> pending = pending(mc, lane, player);
		boolean struck = false;
		for (BlockPos pos : pending) {
			BlockHitResult hit = Miner.aim(player, pos);
			if (hit == null) continue;
			strike(mc, hit);
			struck = true;
			break;
		}
		double limit = pending.isEmpty() ? lane.endCenter() : Math.min(lane.endCenter(), lane.nearFace(pending.getFirst()) - STANDOFF);
		double missing = limit - position;
		boolean atEnd = Math.abs(missing) < 0.3;
		if (pending.isEmpty() && (atEnd || cleaning)) {
			// Sin este estado, retroceder a por un objeto contaría como no haber llegado y volvería a avanzar.
			cleaning = true;
			// El repaso completo es el del último carril; antes solo se salva lo que está por desaparecer.
			boolean last = segment == slices.get(slice).segments().size() - 1;
			ItemEntity left = item(mc, area, null, 0, last ? 0 : OLD_ITEM_TICKS);
			if (left != null) {
				fetch(mc, left);
				return;
			}
			if (atEnd) {
				cleaning = false;
				next();
				return;
			}
		}
		if (miner.busy()) return;
		// Romper deja tiempo de sobra para caminar: se aprovecha para acercarse a los objetos.
		ItemEntity near = struck ? item(mc, area, lane, limit, 0) : null;
		if (near != null) {
			collect(mc, near);
			return;
		}
		// Si se salió del carril a por un objeto y ya no alcanza nada, vuelve al eje.
		if (!struck && !pending.isEmpty() && lateral(lane, player.getX(), player.getZ()) > halfWidth(lane)) {
			requireFloor(mc, lane, Math.signum(missing));
			walk(mc, lane.alongX() ? player.getX() : lane.axisCenter(), lane.alongX() ? lane.axisCenter() : player.getZ());
			return;
		}
		// Hacia atrás solo si quedó algo pendiente que ya no se alcanza.
		if (missing > 0.1 || missing < -0.3 && (pending.isEmpty() || Miner.aim(player, pending.getFirst()) == null)) {
			double ahead = lane.dir() * (position + Math.signum(missing) * 1.5);
			double x = lane.alongX() ? ahead : lane.axisCenter();
			double z = lane.alongX() ? lane.axisCenter() : ahead;
			requireFloor(mc, lane, Math.signum(missing));
			walk(mc, x, z);
		}
	}

	/**
	 * Objeto alcanzable más cercano al nivel del suelo. Con `lane`, solo los que están junto al carril y cerca
	 * del punto de avance `limit`, para no perder de alcance el frente.
	 */
	private ItemEntity item(Minecraft mc, Area box, LanePlan.Segment lane, double limit, int minAge) {
		LocalPlayer player = mc.player;
		double floor = player.getY();
		AABB zone = new AABB(box.minX(), floor - 0.5, box.minZ(), box.maxX() + 1, floor + 1, box.maxZ() + 1);
		return mc.level.getEntitiesOfClass(ItemEntity.class, zone).stream()
			.filter(e -> e.onGround() && e.tickCount >= minAge && chased.getOrDefault(e.getId(), 0) < GIVE_UP_TICKS)
			.filter(e -> Math.abs(e.getX() - player.getX()) > PICKUP || Math.abs(e.getZ() - player.getZ()) > PICKUP)
			.filter(e -> lane == null || besides(lane, e, limit))
			.min(Comparator.comparingDouble(player::distanceToSqr)).orElse(null);
	}

	private static boolean besides(LanePlan.Segment lane, ItemEntity item, double limit) {
		double along = lane.along(item.getX(), item.getZ());
		if (along < limit - MAX_BACKTRACK) return false;
		// Dentro del carril no hace falta tope: más adelante del frente todavía no hay huecos.
		if (lane.box().contains(BlockPos.containing(item.getX(), item.getY() + 0.1, item.getZ()))) return true;
		return along <= limit + MAX_AHEAD && lateral(lane, item.getX(), item.getZ()) <= halfWidth(lane) + SIDE_REACH;
	}

	/** Distancia al eje del carril. */
	private static double lateral(LanePlan.Segment lane, double x, double z) {
		return Math.abs((lane.alongX() ? z : x) - lane.axisCenter());
	}

	private static double halfWidth(LanePlan.Segment lane) {
		Area box = lane.box();
		return (lane.alongX() ? box.maxZ() - box.minZ() + 1 : box.maxX() - box.minX() + 1) / 2.0;
	}

	/** Se acerca a un objeto mientras rompe. */
	private void collect(Minecraft mc, ItemEntity item) {
		chase(item);
		Walker.towards(mc, item.getX(), item.getZ());
	}

	/** Va a por un objeto sin nada que romper. */
	private void fetch(Minecraft mc, ItemEntity item) {
		chase(item);
		Walker.sprintTowards(mc, item.getX(), item.getZ());
	}

	private void chase(ItemEntity item) {
		chased.merge(item.getId(), 1, Integer::sum);
		if (activity.equals("sin objetivo")) activity = "recoge";
	}

	private List<BlockPos> pending(Minecraft mc, LanePlan.Segment lane, LocalPlayer player) {
		Area box = lane.box();
		int here = lane.alongX() ? player.getBlockX() : player.getBlockZ();
		int from = here - (lane.dir() > 0 ? LOOK_BEHIND : LOOK_AHEAD);
		int to = here + (lane.dir() > 0 ? LOOK_AHEAD : LOOK_BEHIND);
		BlockPos min = lane.alongX() ? new BlockPos(Math.max(box.minX(), from), box.minY(), box.minZ())
			: new BlockPos(box.minX(), box.minY(), Math.max(box.minZ(), from));
		BlockPos max = lane.alongX() ? new BlockPos(Math.min(box.maxX(), to), box.maxY(), box.maxZ())
			: new BlockPos(box.maxX(), box.maxY(), Math.min(box.maxZ(), to));
		// Con extremos cruzados `betweenClosed` devolvería bloques de fuera del tramo.
		if (min.getX() > max.getX() || min.getZ() > max.getZ()) return List.of();
		return StreamSupport.stream(BlockPos.betweenClosed(min, max).spliterator(), false)
			.filter(pos -> !mc.level.getBlockState(pos).isAir())
			.map(BlockPos::immutable)
			.sorted(Comparator.<BlockPos>comparingDouble(lane::nearFace).thenComparingInt(pos -> -pos.getY()))
			.toList();
	}

	/** El suelo pertenece a la pasada siguiente y debe estar entero; si falta, parar es mejor que caer. */
	private static void requireFloor(Minecraft mc, LanePlan.Segment lane, double sense) {
		double step = lane.dir() * sense * 0.8;
		BlockPos below = BlockPos.containing(mc.player.getX() + (lane.alongX() ? step : 0), mc.player.getY() - 0.5,
			mc.player.getZ() + (lane.alongX() ? 0 : step));
		if (mc.level.getBlockState(below).getCollisionShape(mc.level, below).isEmpty()) {
			throw new IllegalStateException("Falta el suelo en " + below.toShortString());
		}
	}

	private void next() {
		if (++segment < slices.get(slice).segments().size()) return;
		segment = -1;
		slice++;
	}

	private void strike(Minecraft mc, BlockHitResult hit) {
		if (activity.equals("sin objetivo")) activity = "pica";
		miner.start(mc, hit);
		recent.add(new Broken(hit.getBlockPos().immutable(), tick));
	}

	private void walk(Minecraft mc, double x, double z) {
		if (activity.equals("sin objetivo")) activity = "avanza";
		Walker.towards(mc, x, z);
	}

	@Override
	public String activity(Minecraft mc) {
		return activity;
	}

	@Override
	public boolean finished() {
		return finished;
	}

	@Override
	public void stop(Minecraft mc) {
		Walker.stop(mc);
		miner.stop(mc);
	}
}
