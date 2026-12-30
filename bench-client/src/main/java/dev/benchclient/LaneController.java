package dev.benchclient;

import dev.benchclient.core.Params;
import java.util.Map;
import java.util.LinkedHashMap;
import dev.benchclient.core.Decisions;
import dev.benchclient.core.Ores;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Walls;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Controlador propio: despeja carriles rectos girando y rompiendo en el mismo tick. Ver docs/03-diseno-controlador.md. */
final class LaneController implements Controller {
	/** Al aterrizar, cliente y servidor pueden discrepar un tick sobre si el jugador toca el suelo. */
	private final int GROUNDED_TICKS;
	/** Distancia que se mantiene entre el jugador y el primer bloque pendiente. */
	private final double STANDOFF;
	/** Cuánto se mira hacia atrás y hacia delante, en bloques. */
	private final int LOOK_BEHIND;
	private final int LOOK_AHEAD;
	/** Un rechazo del servidor llega un viaje de red después: se vigila lo roto durante este tiempo. */
	private final int WATCH_TICKS;

	/** El juego recoge a unos 1,4 bloques por eje; más cerca que esto, el objeto ya viene de camino. */
	private final double PICKUP;
	/** Cuánto se puede retroceder a por un objeto sin perder de alcance el frente. */
	private final double MAX_BACKTRACK;
	/** Cuánto más allá del borde del carril se recoge mientras se rompe, y cuánto por delante del punto de avance. */
	private final double SIDE_REACH;
	private final double MAX_AHEAD;
	/** Ticks de desvío mientras rompe tras los que ya no se insiste con un objeto. */
	private final int MAX_COLLECT_TICKS;
	/**
	 * Desaparecen a los 6000 ticks: con esta edad ya no se puede esperar al repaso del final de la pasada. El margen
	 * cubre un carril entero (unos 1300 ticks) más el viaje.
	 */
	private final int OLD_ITEM_TICKS;
	/** Lo que esté a menos de esto al acabar un carril se recoge antes de girar. */
	private final double LANE_END_REACH;
	/** Un recordado que no está aquí, a menos de esta distancia, ya no existe: se ve hasta el doble de lejos. */
	private final double FORGET_DISTANCE;
	/**
	 * Un objeto recién soltado cae y tarda en poder recogerse (10 ticks más la red): antes de girar se le espera.
	 * El segundo tope evita esperar siempre por uno que no llega a posarse.
	 */
	private final int SETTLE_TICKS;
	private final int MAX_FALL_TICKS;
	/** Cuánto más allá del borde del sector se buscan objetos. */
	private final int SECTOR_MARGIN;
	/**
	 * Al tapar un hueco, el servidor expulsa hacia el área lo que quedara dentro, pero el cliente no simula esa
	 * expulsión y lo sigue viendo en la pared. Tras parchar se va a por lo que parezca estar hasta a esta distancia.
	 */
	private final double EMBEDDED;
	/** Hasta qué altura sobre los pies se recoge sin saltar: el cuerpo, 1,8, y el medio bloque de alcance. */
	private final double STANDING_REACH;
	/** Y saltando. Con lo que flote más arriba no se insiste: los demás workers estarían esperando para nada. */
	private final double JUMPING_REACH;
	/** Un objeto se sostiene en el borde de un bloque con el centro hasta a esta distancia: la mitad de su ancho, y algo. */
	private final double OVERHANG;
	/** Tope del repaso de un sector: pasado esto se sigue, aunque quede algo. */
	private final int SECTOR_END_TICKS;
	/** Distancia mínima al borde de la franja donde el vecino ya bajó. */
	private final double EDGE;
	/** Cuánto se mira dentro de la franja vecina, y a lo largo del borde, para saber si ya está bajando ahí. */
	private final int DROP_DEPTH;
	private final int DROP_ALONG;
	/** Una espera más larga que esto (10 minutos) es que el permiso del runner no va a llegar. */
	private final int MAX_WAIT_TICKS;
	/** Lo que puede tardar la respuesta a una rotura, para la traza: ida y vuelta de unos 250 ms, y margen. */
	private final int CONFIRM_TICKS;
	/** Sin tocar la pared este tiempo antes de cerrar el sector: grava, fluidos y rechazos ya se ven (1 s). */
	private final int SETTLED_WALL_TICKS;
	/** Veces que la revisión final puede volver a la pared. */
	private final int WALL_RETRIES;
	/** Rayos por tick para picar de camino. */
	private final int PASSING_RAYS;
	/** Tope de rayos de cada muestra de `reach`. */
	private final int REACH_RAYS;

	private record Broken(BlockPos pos, int tick) {}

	private final Miner miner;
	private final List<LanePlan.Slice> slices;
	private final ArrayDeque<Broken> recent = new ArrayDeque<>();
	private final ItemMemory items;
	private final Params params;
	private final String BLOCKED_ITEM;
	/** Lo que mira por delante en busca de bloques que corten el paso. */
	private final double WAY_AHEAD;
	/** Sin avanzar tanto tiempo, se cambia de plan. */
	private final int STUCK_TICKS;
	/** Dónde estaba la última vez que avanzó un desplazamiento, y desde cuándo; `stuckAt` es el último tick que se pidió andar. */
	private double stuckX, stuckZ;
	private int stuckSince, stuckAt = -10;
	/** Tope de espera ante un hueco en el suelo, desde cuándo se espera y el último tick que se vio. */
	private final int GAP_TICKS;
	private int gapSince, gapAt = -10;
	/** Ticks metido en un hueco de un bloque del suelo; el último salto para salir y a qué altura iba. */
	private int sunk, jumpedAt = -100, jumpedTo;
	private final Area area;
	private int slice;
	/** −1 mientras baja a la pasada. */
	private int segment = -1;
	private int tick;
	private int grounded;
	/** Carril terminado: solo falta recoger lo que quedó en el suelo. */
	private boolean cleaning;
	private String activity = "sin objetivo";
	private String lastActivity = "sin objetivo";
	private boolean finished;
	private int abandoned;
	/** Caja de todo el equipo: fuera de ella no se busca nada. */
	private final Area team;
	/** Aviso de sector terminado, con su índice. */
	private final IntConsumer onSector;
	/** Tick en que empezó el repaso del sector actual, o −1. */
	private int sectorEnd = -1;
	/** En equipo hay vecinos que pueden ir por otro nivel, y el final de cada pasada lo coordina el runner. */
	private final boolean byTeam;
	private final int passes;
	private final int perPass;
	/** Avisos de sectores de una pasada terminados y de su piso ya verificado, con su índice. */
	private final IntConsumer onPass;
	private final IntConsumer onFloor;
	/** Ticks que se queda quieto tras cada sector, para probar que los demás esperan. */
	private final int pauseTicks;
	private int pause;
	/** Última pasada que el runner permite empezar. */
	private int allowed;
	/** Pisos que el runner permite repasar y pisos que ya se dieron por limpios. */
	private int reviewable;
	private int closed;
	/** Tick en que empezó el repaso del piso, o −1. */
	private int review = -1;
	private final ArrayDeque<Vec3> tour = new ArrayDeque<>();
	private int waiting;
	/** Último tick en que la excavación tuvo el control. */
	private int acted;
	/**
	 * Casillas (x, z) pegadas al área y abiertas hacia ella, como la puerta del depósito: ahí pueden caer objetos, que
	 * se recogen asomándose desde dentro.
	 */
	private List<BlockPos> openings = List.of();
	private List<Walls.Cube> accesses = List.of();
	/** Viaje en curso a un acceso o de vuelta, objeto al que se va (o null) y si se está fuera del sector. */
	private Travel climb;
	private Integer climbItem;
	private boolean climbed;
	private int climbWait;
	/** Objetos de los accesos ya intentados: una vez cada uno. */
	private final Set<Integer> climbTried = new HashSet<>();
	/** Aviso interno de sector terminado, antes del que va al runner. */
	private Runnable onSectorEnd = () -> {};
	/** Sector suelto del orquestador: el piso lo cierra él, aquí se termina con el sector. */
	private boolean assigned;
	/** Repaso de un sector ya excavado: solo mira y recoge. */
	private boolean inspect;
	/** Permiso para empezar otro bloque: el tope de cadencia. */
	private BooleanSupplier mayStrike = () -> true;
	/** El mineral y el parche de la pared, o null. */
	private WallRepair repair;
	/** La pared ya se hizo, o se está haciendo. */
	private boolean repairing;
	private boolean repaired;
	/** Último tick en que se picó o se puso algo en la pared, y veces que la revisión final volvió a ella. */
	private int wallActed;
	private int wallRetries;
	/** En este tick se picó de camino: el giro está ocupado y no se puede correr. */
	private boolean passed;

	LaneController(Area area, int width, int height) {
		this(area, LanePlan.of(area, width, height), area, 1, 0, index -> {}, index -> {}, index -> {});
	}

	LaneController(Area area, List<LanePlan.Slice> slices, Area team, int passes, int pauseTicks,
			IntConsumer onSector, IntConsumer onPass, IntConsumer onFloor) {
		this(Params.DEFAULT, area, slices, team, passes, pauseTicks, onSector, onPass, onFloor);
	}

	/** Por sectores: `area` es la franja propia, fuera de la cual nunca se rompe. */
	LaneController(Params params, Area area, List<LanePlan.Slice> slices, Area team, int passes, int pauseTicks,
			IntConsumer onSector, IntConsumer onPass, IntConsumer onFloor) {
		this.params = params;
		items = new ItemMemory(params);
		BLOCKED_ITEM = params.text("LaneController.BLOCKED_ITEM");
		WAY_AHEAD = params.real("LaneController.WAY_AHEAD");
		STUCK_TICKS = params.integer("LaneController.STUCK_TICKS");
		GAP_TICKS = params.integer("LaneController.GAP_TICKS");
		GROUNDED_TICKS = params.integer("LaneController.GROUNDED_TICKS");
		STANDOFF = params.real("LaneController.STANDOFF");
		LOOK_BEHIND = params.integer("LaneController.LOOK_BEHIND");
		LOOK_AHEAD = params.integer("LaneController.LOOK_AHEAD");
		WATCH_TICKS = params.integer("LaneController.WATCH_TICKS");
		PICKUP = params.real("LaneController.PICKUP");
		MAX_BACKTRACK = params.real("LaneController.MAX_BACKTRACK");
		SIDE_REACH = params.real("LaneController.SIDE_REACH");
		MAX_AHEAD = params.real("LaneController.MAX_AHEAD");
		MAX_COLLECT_TICKS = params.integer("LaneController.MAX_COLLECT_TICKS");
		OLD_ITEM_TICKS = params.integer("LaneController.OLD_ITEM_TICKS");
		LANE_END_REACH = params.real("LaneController.LANE_END_REACH");
		FORGET_DISTANCE = params.real("LaneController.FORGET_DISTANCE");
		SETTLE_TICKS = params.integer("LaneController.SETTLE_TICKS");
		MAX_FALL_TICKS = params.integer("LaneController.MAX_FALL_TICKS");
		SECTOR_MARGIN = params.integer("LaneController.SECTOR_MARGIN");
		EMBEDDED = params.real("LaneController.EMBEDDED");
		STANDING_REACH = params.real("LaneController.STANDING_REACH");
		JUMPING_REACH = params.real("LaneController.JUMPING_REACH");
		OVERHANG = params.real("LaneController.OVERHANG");
		SECTOR_END_TICKS = params.integer("LaneController.SECTOR_END_TICKS");
		EDGE = params.real("LaneController.EDGE");
		DROP_DEPTH = params.integer("LaneController.DROP_DEPTH");
		DROP_ALONG = params.integer("LaneController.DROP_ALONG");
		MAX_WAIT_TICKS = params.integer("LaneController.MAX_WAIT_TICKS");
		CONFIRM_TICKS = params.integer("LaneController.CONFIRM_TICKS");
		SETTLED_WALL_TICKS = params.integer("LaneController.SETTLED_WALL_TICKS");
		WALL_RETRIES = params.integer("LaneController.WALL_RETRIES");
		PASSING_RAYS = params.integer("LaneController.PASSING_RAYS");
		REACH_RAYS = params.integer("LaneController.REACH_RAYS");
		this.byTeam = team != area;
		this.passes = passes;
		this.perPass = slices.size() / passes;
		this.onPass = onPass;
		this.onFloor = onFloor;
		this.pauseTicks = pauseTicks;
		this.area = area;
		this.slices = slices;
		this.team = team;
		this.onSector = onSector;
		miner = new Miner(area);
	}

	/** El único sector de la lista viene del orquestador. */
	void assigned(boolean onlyInspect, BooleanSupplier pace) {
		assigned = true;
		inspect = onlyInspect;
		mayStrike = pace;
	}

	void wantsStone(BooleanSupplier wanted) {
		miner.wantsStone(wanted);
	}

	/** Al acabar el sector se sacará el mineral de su pared y se tapará lo abierto. */
	void walls(Walls walls) {
		repair = new WallRepair(params, slices.getFirst().sector(), walls, miner, mayStrike);
	}

	/** La pared está parada por falta de piedra. */
	boolean needsStone() {
		return repairing && repair.needsStone();
	}

	/** Bloques que quedan en el sector. */
	int remaining(Game mc) {
		return solid(mc, slices.getFirst().sector()).size();
	}

	/** Para la traza: desde aquí se podría picar ya algo del sector; null si se gastan los rayos sin saberlo. Solo lee. */
	@Override
	public Boolean reach(Game mc) {
		Game.Body player = mc.player();
		Area sector = slices.getFirst().sector();
		Vec3 eye = player.getEyePosition();
		double range = player.blockInteractionRange();
		BlockPos from = BlockPos.containing(Math.max(sector.minX(), eye.x - range - 1), Math.max(sector.minY(), eye.y - range - 1),
			Math.max(sector.minZ(), eye.z - range - 1));
		BlockPos to = BlockPos.containing(Math.min(sector.maxX(), eye.x + range + 1), Math.min(sector.maxY(), eye.y + range + 1),
			Math.min(sector.maxZ(), eye.z + range + 1));
		// Con extremos cruzados `betweenClosed` devolvería bloques de fuera del sector.
		if (from.getX() > to.getX() || from.getY() > to.getY() || from.getZ() > to.getZ()) return false;
		List<BlockPos> near = StreamSupport.stream(BlockPos.betweenClosed(from, to).spliterator(), false)
			.filter(pos -> !mc.level().getBlockState(pos).isAir() && !mc.level().getBlockState(pos).liquid())
			.filter(pos -> new AABB(pos).distanceToSqr(eye) <= range * range && exposed(mc, eye, pos))
			.map(BlockPos::immutable)
			.sorted(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(eye)))
			.toList();
		int[] rays = {REACH_RAYS};
		for (BlockPos pos : near) {
			if (Miner.aimFrom(player, eye, pos, null, () -> rays[0]-- > 0) != null) return true;
			if (rays[0] < 0) return null;
		}
		return false;
	}

	/** Alguna cara que mira a los ojos no está tapada por un bloque entero: a lo enterrado no se le lanzan rayos. */
	private static boolean exposed(Game mc, Vec3 eye, BlockPos pos) {
		for (Direction face : Direction.values()) {
			BlockPos neighbor = pos.relative(face);
			if (eye.subtract(Vec3.atCenterOf(pos).relative(face, 0.5)).dot(face.getUnitVec3()) > 0
				&& !mc.level().getBlockState(neighbor).isCollisionShapeFullBlock(mc.level().blocks(), neighbor)) return true;
		}
		return false;
	}

	/** Accesos junto al sector (la rampa, el depósito), a cualquier altura: al final se va a por lo que haya caído en ellos. */
	void accesses(List<Walls.Cube> accesses) {
		this.accesses = accesses;
	}

	void openings(List<BlockPos> openings) {
		this.openings = openings;
	}

	void afterSector(Runnable action) {
		onSectorEnd = action;
	}

	/** El runner permite empezar la pasada `pass`, contada desde 0. */
	void allow(int pass) {
		allowed = Math.max(allowed, pass);
	}

	/** Todo el equipo terminó los sectores de la pasada `pass`: se puede repasar la franja entera de ese piso. */
	void allowReview(int pass) {
		reviewable = Math.max(reviewable, pass + 1);
	}

	@Override
	public void start(Game mc) {
		// Ya estaba quieto en el suelo cuando empezó la ventana.
		grounded = GROUNDED_TICKS;
	}

	@Override
	public void tick(Game mc) {
		try {
			step(mc);
		} catch (RuntimeException error) {
			throw located(mc, error);
		}
	}

	/** Lo que sigue corriendo aunque otra tarea tenga el control: reloj, memoria de objetos y vigilancia del suelo. */
	void observe(Game mc) {
		try {
			tick++;
			grounded = mc.player().onGround() ? grounded + 1 : 0;
			remember(mc);
			if (byTeam) requireLevel(mc.player());
		} catch (RuntimeException error) {
			throw located(mc, error);
		}
	}

	/** El runner solo recibe este texto: debe bastar para saber dónde y haciendo qué falló. */
	private IllegalStateException located(Game mc, RuntimeException error) {
		return new IllegalStateException(error.getMessage() + " | " + state(mc.player()), error);
	}

	/** Se puede soltar: en el suelo, sin bloque a medias, sin rechazo por repetir y sin bajar por el pozo. */
	boolean canYield(Game mc) {
		// Con un hueco a medias no se va al depósito: primero se parcha.
		return grounded >= GROUNDED_TICKS && !miner.busy() && returned(mc) == null && !activity.equals("baja")
			&& !(repairing && repair.busy()) && !climbing();
	}

	/** Hay un bloque a medias. */
	boolean striking() {
		return miner.busy();
	}

	/** El sector solo se repasa: no se rompe nada. */
	boolean inspecting() {
		return inspect;
	}

	/**
	 * Al recuperar el control, lo roto antes de soltarlo se vuelve a vigilar el tiempo completo: un rechazo llegado
	 * entretanto no puede caducar sin mirarse. Los topes de los repasos tampoco cuentan el tiempo fuera.
	 */
	void rewatch() {
		int away = tick - acted;
		if (sectorEnd >= 0) sectorEnd += away;
		if (review >= 0) review += away;
		acted = tick;
		List<Broken> watched = List.copyOf(recent);
		recent.clear();
		watched.forEach(broken -> recent.add(new Broken(broken.pos, tick)));
	}

	/** Lo que hay que guardar para seguir tras un cierre; el punto de trabajo lo pone quien guarda. */
	SavedState save(double x, double y, double z, String deposit) {
		return new SavedState(slice, segment, closed, allowed, reviewable, x, y, z, deposit);
	}

	void restore(SavedState saved) {
		slice = saved.slice();
		segment = saved.segment();
		closed = saved.closed();
		allowed = saved.allowed();
		reviewable = saved.reviewable();
	}

	private String state(Game.Body player) {
		return String.format(Locale.ROOT, "posición %.2f %.2f %.2f, pasada %d de %d, sector %d, tramo %d, actividad %s (antes %s), tick %d",
			player.getX(), player.getY(), player.getZ(), (closing() ? closed : Math.min(slice / perPass, passes - 1)) + 1, passes,
			slice % perPass + 1, segment, activity, lastActivity, tick);
	}

	private void step(Game mc) {
		Game.Body player = mc.player();
		acted = tick;
		lastActivity = activity;
		activity = "sin objetivo";
		passed = false;
		Walker.stop(mc);
		if (Trace.on()) Trace.state(baseState(player));
		if (climbOut(mc)) return;
		if (grounded < GROUNDED_TICKS) {
			// Una ruta en marcha sigue en el aire: sin teclas, un salto a un escalón cae donde empezó.
			if (mc.route().active()) mc.route().follow();
			return;
		}
		if (inspect) {
			inspectSector(mc);
			return;
		}
		double back = safeX(mc, player.getX(), player.getZ());
		if (back != player.getX()) Walker.towards(mc, back, player.getZ());
		while (!recent.isEmpty() && tick - recent.peek().tick > WATCH_TICKS) recent.poll();

		if (miner.busy()) {
			activity = "pica";
			if (repairing) {
				Trace.wall();
				wallActed = tick;
			}
			miner.resume(mc);
			return;
		}
		BlockPos returned = returned(mc);
		if (returned != null) {
			BlockHitResult hit = Miner.aim(player, returned);
			if (Decisions.on()) noteReturned(mc, returned, hit != null);
			if (hit != null) strike(mc, hit);
			else walk(mc, returned.getX() + 0.5, returned.getZ() + 0.5);
			return;
		}
		if (pause > 0) {
			pause--;
			activity = "pausa";
			Trace.state(Trace.Do.ESPERA_OTRO);
			return;
		}
		if (closing()) {
			close(mc);
			return;
		}
		if (slice >= slices.size()) {
			if (byTeam && !assigned) {
				Trace.state(Trace.Do.ESPERA_SECTOR);
				return;
			}
			// Solo termina cuando ya no puede llegar ningún rechazo.
			activity = "comprueba";
			Trace.state(Trace.Do.REPASO_MIRA);
			if (!sweep(mc)) finished = recent.isEmpty();
			return;
		}
		if (byTeam && segment < 0 && slice / perPass > allowed) {
			await("adelante");
			return;
		}
		waiting = 0;
		if (sectorEnd >= 0) finishSector(mc, slices.get(slice).sector());
		else if (segment < 0) descend(mc, slices.get(slice));
		else advance(mc, slices.get(slice).segments().get(segment));
	}

	/** En qué está el tick si nada más concreto lo apunta después. */
	private Trace.Do baseState(Game.Body player) {
		if (climbing()) return climbItem != null ? Trace.Do.OBJETO_FINAL_CAMINO : Trace.Do.MUEVE_VUELTA;
		if (repairing) return Trace.Do.PARED_ESPERA;
		if (inspect || sectorEnd >= 0) return Trace.Do.REPASO_MIRA;
		// Todavía cayendo por el pozo.
		boolean dropping = grounded < GROUNDED_TICKS && segment < 0 && slice < slices.size() && player.getY() >= slices.get(slice).floorY() + 0.01;
		if (dropping) return Trace.Do.MUEVE_BAJA;
		// Van en orden de rotura: basta con el último.
		return !recent.isEmpty() && tick - recent.peekLast().tick <= CONFIRM_TICKS ? Trace.Do.MINA_SERVIDOR : Trace.Do.MINA_BUSCA;
	}

	/** Excavado el sector, o repasando: los objetos cuentan aparte. */
	private boolean wrapping() {
		return inspect || sectorEnd >= 0 || closing() || slice >= slices.size();
	}

	private Trace.Do objectWalk() {
		return wrapping() ? Trace.Do.OBJETO_FINAL_CAMINO : Trace.Do.OBJETO_CAMINO;
	}

	private Trace.Do objectWait() {
		return wrapping() ? Trace.Do.OBJETO_FINAL_ESPERA : Trace.Do.OBJETO_ESPERA;
	}

	/** Terminó los sectores de una pasada y su piso aún no está dado por limpio. */
	private boolean closing() {
		return byTeam && !assigned && closed < slice / perPass;
	}

	/** Pasa por los dos extremos, recoge lo que vea y termina; con bloques a la vista no hace falta seguir. */
	private void inspectSector(Game mc) {
		Area sector = slices.getFirst().sector();
		if (review < 0) {
			review = tick;
			items.newPass();
			double x = (sector.minX() + sector.maxX() + 1) / 2.0;
			double quarter = (sector.maxZ() - sector.minZ() + 1) / 4.0;
			tour.add(new Vec3(x, 0, sector.minZ() + quarter));
			tour.add(new Vec3(x, 0, sector.maxZ() + 1 - quarter));
		}
		activity = "repaso";
		Trace.state(Trace.Do.REPASO_MIRA);
		if (!solid(mc, sector).isEmpty() || tick - review > SECTOR_END_TICKS) {
			finished = true;
			return;
		}
		if (!tour.isEmpty()) {
			Vec3 point = tour.peek();
			if (Math.hypot(point.x - mc.player().getX(), point.z - mc.player().getZ()) < 1) tour.poll();
			else moveTo(mc, point.x, point.z);
			return;
		}
		if (!sweep(mc)) finished = true;
	}

	/** La franja entera en la altura del piso que se está cerrando. */
	private Area floorBox() {
		LanePlan.Slice first = slices.get(closed * perPass);
		return new Area(area.minX(), first.floorY(), area.minZ(), area.maxX(), first.sector().maxY(), area.maxZ());
	}

	private void await(String order) {
		activity = "espera";
		Trace.state(Trace.Do.ESPERA_SECTOR);
		if (++waiting > MAX_WAIT_TICKS) {
			throw new IllegalStateException("El runner no envió \"" + order + "\" tras " + MAX_WAIT_TICKS / 20 + " s de espera");
		}
	}

	/** Solo puede estar bajo el suelo de la pasada anterior quien baja por su pozo; bajo el de la actual, nadie. */
	private void requireLevel(Game.Body player) {
		// Fuera de la planta no hay pasada: el depósito puede estar más abajo.
		if (!inTeam(player.getX(), player.getZ())) return;
		int level = floor();
		if (slice > 0 && slice < slices.size() && segment < 0) {
			LanePlan.Slice target = slices.get(slice);
			boolean inPit = slice / perPass <= allowed
				&& Math.abs(player.getX() - target.entryX()) < 0.8 && Math.abs(player.getZ() - target.entryZ()) < 0.8;
			if (!inPit) level = slices.get(slice - 1).floorY();
		}
		if (player.getY() >= level - 0.01) {
			sunk = 0;
			return;
		}
		// Un bloque es un hueco que alguien iba a tapar: se sale de un salto. Más hondo, o sin poder salir, se para.
		if (player.getY() < level - 1.01 || ++sunk > GAP_TICKS) {
			throw new IllegalStateException("Cayó bajo el suelo de su pasada (y = " + level + ")");
		}
		if (sunk == 1) {
			BenchClient.LOGGER.info("Metió el pie en un hueco del suelo en {} {} (sector {}, tramo {}, tick {})", player.getX(), player.getZ(),
				slice, segment, tick);
		}
	}

	/** Desde un hueco de un bloque, salta a la casilla de al lado que lo permita. False si no está en uno. */
	private boolean climbOut(Game mc) {
		// Una ruta en marcha ya sabe subir un escalón.
		if (sunk == 0 || mc.route().active()) return false;
		Game.Body player = mc.player();
		Trace.state(Trace.Do.ESPERA_OTRO);
		Walker.stop(mc);
		int level = Mth.floor(player.getY() + 0.01) + (player.onGround() ? 1 : 0);
		if (!player.onGround() && tick - jumpedAt > 20) return true;
		BlockPos foot = BlockPos.containing(player.getX(), player.onGround() ? level : jumpedTo, player.getZ());
		BlockPos best = null;
		for (net.minecraft.core.Direction side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
			BlockPos next = foot.relative(side);
			if (empty(mc, next.below()) || !empty(mc, next) || !empty(mc, next.above())) continue;
			if (best == null || Vec3.atCenterOf(next).distanceToSqr(player.position()) < Vec3.atCenterOf(best).distanceToSqr(player.position())) best = next;
		}
		if (best == null) return true;
		Walker.towards(mc, best.getX() + 0.5, best.getZ() + 0.5);
		if (player.onGround()) {
			Walker.jump(mc);
			jumpedAt = tick;
			jumpedTo = level;
		}
		return true;
	}

	/**
	 * Hay hueco al nivel del suelo del jugador en la franja vecina, cerca del tramo de borde entre él y `z`. Se mira
	 * más allá de la primera columna porque el vecino puede estar cavando hacia el borde.
	 */
	private boolean lowered(Game mc, int side, double z) {
		int y = Mth.floor(mc.player().getY() - 0.5);
		int edge = side < 0 ? area.minX() - 1 : area.maxX() + 1;
		int from = Math.max(team.minZ(), Mth.floor(Math.min(mc.player().getZ(), z)) - DROP_ALONG);
		int to = Math.min(team.maxZ(), Mth.floor(Math.max(mc.player().getZ(), z)) + DROP_ALONG);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = edge, i = 0; i < DROP_DEPTH && x >= team.minX() && x <= team.maxX(); x += side, i++) {
			for (int at = from; at <= to; at++) {
				pos.set(x, y, at);
				if (mc.level().getBlockState(pos).getCollisionShape(mc.level().blocks(), pos).isEmpty()) return true;
			}
		}
		return false;
	}

	/** El punto cae en la planta del área del equipo. */
	boolean inTeam(double x, double z) {
		return x >= team.minX() && x < team.maxX() + 1 && z >= team.minZ() && z < team.maxZ() + 1;
	}

	/** El objetivo en X de cualquier movimiento, recortado a la franja propia donde el vecino ya bajó. */
	double safeX(Game mc, double x, double z) {
		if (!byTeam) return x;
		// Se anticipa la inercia: soltar las teclas no frena en seco.
		double next = mc.player().getX() + mc.player().getDeltaMovement().x * 3;
		double min = area.minX() + EDGE;
		double max = area.maxX() + 1 - EDGE;
		if ((x < min + 0.1 || next < min) && lowered(mc, -1, z)) x = Math.max(x, next < min ? min + 1 : min + 0.1);
		if ((x > max - 0.1 || next > max) && lowered(mc, 1, z)) x = Math.min(x, next > max ? max - 1 : max - 0.1);
		return x;
	}

	/** El sector en curso; en el repaso de un piso, la franja entera. */
	private Area sector() {
		if (closing()) return floorBox();
		return slices.get(Math.min(slice, slices.size() - 1)).sector();
	}

	/**
	 * Objetos y bloques de la franja completa antes de dar el piso por limpio: nadie baja hasta que todo el equipo lo
	 * haya hecho. Si no queda limpio dentro del tope, la corrida falla.
	 */
	private void close(Game mc) {
		if (reviewable <= closed) {
			await("repaso");
			return;
		}
		waiting = 0;
		if (review < 0) {
			review = tick;
			items.newPass();
			if (passes > 1) {
				// Lo que cayó lejos puede no haberse visto nunca: se pasa por los dos sectores antes de repasar.
				double x = (area.minX() + area.maxX() + 1) / 2.0;
				double quarter = (area.maxZ() - area.minZ() + 1) / 4.0;
				double near = area.minZ() + quarter;
				double far = area.maxZ() + 1 - quarter;
				boolean low = Math.abs(mc.player().getZ() - near) < Math.abs(mc.player().getZ() - far);
				tour.add(new Vec3(x, 0, low ? near : far));
				tour.add(new Vec3(x, 0, low ? far : near));
			}
		}
		activity = "repaso";
		Trace.state(Trace.Do.REPASO_MIRA);
		if (tick - review > SECTOR_END_TICKS) {
			throw new IllegalStateException("El repaso del piso " + (closed + 1) + " agotó su tope: quedan " + solid(mc, floorBox()).size()
				+ " bloques y " + items.all().stream().filter(item -> reachable(mc, item)).count() + " objetos");
		}
		if (!tour.isEmpty()) {
			Vec3 point = tour.peek();
			if (Math.hypot(point.x - mc.player().getX(), point.z - mc.player().getZ()) < 1) tour.poll();
			else moveTo(mc, point.x, point.z);
			return;
		}
		if (sweep(mc)) return;
		List<BlockPos> left = solid(mc, floorBox());
		if (!left.isEmpty()) {
			clear(mc, left);
			return;
		}
		// Aún puede llegar un rechazo del servidor.
		if (!recent.isEmpty()) return;
		review = -1;
		onFloor.accept(closed);
		closed++;
		finished = closed == passes;
	}

	/** Rompe el primero que se alcance o camina hacia el más cercano. */
	private void clear(Game mc, List<BlockPos> left) {
		Vec3 eye = mc.player().getEyePosition();
		int index = 0;
		for (BlockPos pos : left) {
			BlockHitResult hit = Miner.aim(mc.player(), pos);
			if (hit == null) {
				index++;
				continue;
			}
			Choices.blocks("repaso", eye, left, index, index, p -> Vec3.atCenterOf(p).distanceToSqr(eye));
			strike(mc, hit);
			return;
		}
		Choices.blocks("repaso", eye, left, -1, left.size(), p -> Vec3.atCenterOf(p).distanceToSqr(eye));
		moveTo(mc, left.getFirst().getX() + 0.5, left.getFirst().getZ() + 0.5);
	}

	/** Algo que se rompió hace poco y vuelve a estar: el servidor lo rechazó o puso un mineral. */
	private BlockPos returned(Game mc) {
		Vec3 eye = mc.player().getEyePosition();
		// El agua o la lava que entra desde la pared no es un rechazo. Lo picado de camino en un tramo que aún falta se
		// rehace al llegar a él: ir ahora en línea recta chocaría con lo que hay en medio.
		return recent.stream().map(Broken::pos).filter(pos -> !mc.level().getBlockState(pos).isAir() && !mc.level().getBlockState(pos).liquid() && !later(pos))
			.min(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(eye))).orElse(null);
	}

	/** Lo roto hace poco que volvió: el más cercano, y por qué no los demás. */
	private void noteReturned(Game mc, BlockPos returned, boolean visible) {
		Vec3 eye = mc.player().getEyePosition();
		List<BlockPos> back = recent.stream().map(Broken::pos).distinct()
			.filter(pos -> !mc.level().getBlockState(pos).isAir() && !mc.level().getBlockState(pos).liquid() && !later(pos))
			.sorted(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(eye))).toList();
		// Solo se le buscó línea de visión a ese.
		Choices.blocks("vuelto", eye, back, visible ? back.indexOf(returned) : -1, back.indexOf(returned) + 1,
			p -> Vec3.atCenterOf(p).distanceToSqr(eye));
	}

	/** Qué toca en el carril: seguir su tramo, volver al final o repasar el sector. */
	private void noteLane(String next) {
		if (!Decisions.on() || slice >= slices.size()) return;
		Decisions.Builder decision = Decisions.of("carril", "en-orden@1").en("sector", slice).en("limpiando", cleaning);
		int count = slices.get(slice).segments().size();
		for (int i = 0; i < count; i++) {
			Decisions.Candidate candidate = decision.candidate().id("sector", slice).id("tramo", i).score(i);
			if (next.equals("tramo") && i == segment) decision.chose(candidate);
			else candidate.discard(i < segment ? "hecho" : i == segment ? "despejado" : "aún no toca");
		}
		for (String other : List.of("volver", "repasar")) {
			Decisions.Candidate candidate = decision.candidate().id("paso", other).score(count);
			if (next.equals(other)) decision.chose(candidate);
			else candidate.discard("aún no toca");
		}
		decision.commit();
	}

	private void descend(Game mc, LanePlan.Slice target) {
		Game.Body player = mc.player();
		if (player.getY() < target.floorY() + 0.01) {
			// Desde el sector anterior se entra por un punto ya despejado, sin cruzar lo que falta por picar.
			if (target.sector() != null && slice > 0 && Math.hypot(player.getX() - target.entryX(), player.getZ() - target.entryZ()) > 0.3) {
				moveTo(mc, target.entryX(), target.entryZ());
				return;
			}
			segment = 0;
			advance(mc, target.segments().getFirst());
			return;
		}
		activity = "baja";
		Trace.state(Trace.Do.MUEVE_BAJA);
		if (Math.hypot(player.getX() - target.entryX(), player.getZ() - target.entryZ()) > 0.15) {
			walk(mc, target.entryX(), target.entryZ());
			return;
		}
		BlockHitResult hit = Miner.aim(player, player.blockPosition().below());
		Choices.blocks("baja", player.getEyePosition(), List.of(player.blockPosition().below()), hit == null ? -1 : 0, 1);
		if (hit != null) strike(mc, hit);
	}

	private void advance(Game mc, LanePlan.Segment lane) {
		Game.Body player = mc.player();
		double position = lane.along(player.getX(), player.getZ());
		// Por capas desde la más cercana y de arriba abajo: nada queda atrás y lo de abajo se ve antes.
		List<BlockPos> pending = pending(mc, lane, player);
		noteLane("tramo");
		boolean struck = false;
		int chosen = -1;
		int index = 0;
		Vec3 from = player.getEyePosition();
		for (BlockPos pos : pending) {
			BlockHitResult hit = Miner.aim(player, pos);
			index++;
			if (hit == null) continue;
			chosen = index - 1;
			Choices.blocks("carril", from, pending, chosen, index, lane::nearFace, p -> -p.getY());
			strike(mc, hit);
			struck = true;
			break;
		}
		if (!struck) Choices.blocks("carril", from, pending, -1, pending.size(), lane::nearFace, p -> -p.getY());
		double limit = pending.isEmpty() ? lane.endCenter() : Math.min(lane.endCenter(), lane.nearFace(pending.getFirst()) - STANDOFF);
		double missing = limit - position;
		boolean atEnd = Math.abs(missing) < 0.3;
		if (pending.isEmpty() && (atEnd || cleaning)) {
			// Los tramos de unión no se repasan: desde ellos la recta a un carril anterior puede chocar con lo sin picar.
			if (lane.alongX()) {
				next();
				return;
			}
			// Sin este estado, retroceder a por un objeto contaría como no haber llegado y volvería a avanzar.
			cleaning = true;
			// El repaso completo es el del último carril; antes solo lo cercano y lo que está por desaparecer. Lo que
			// está en los tramos que faltan se recoge al pasar.
			if (segment == slices.get(slice).segments().size() - 1) {
				if (slices.get(slice).sector() != null) {
					sectorEnd = tick;
					noteLane("repasar");
					finishSector(mc, slices.get(slice).sector());
				} else if (!sweep(mc)) {
					cleaning = false;
					next();
				}
				return;
			}
			passing(mc);
			ItemMemory.Item left = nearest(mc, "fin-carril", item -> tick - item.firstSeen >= SETTLE_TICKS
				&& (distance(player, item) < LANE_END_REACH || tick - item.firstSeen >= OLD_ITEM_TICKS) && !ahead(item) && !postponed(mc, item));
			if (left != null) {
				fetch(mc, left);
				return;
			}
			if (settling(mc, LANE_END_REACH, item -> !ahead(item) && !postponed(mc, item))) {
				chasing();
				Trace.state(objectWait());
				return;
			}
			if (atEnd && lateral(lane, player.getX(), player.getZ()) <= halfWidth(lane)) {
				cleaning = false;
				next();
			} else {
				noteLane("volver");
				goBack(mc, lane);
			}
			return;
		}
		if (miner.busy()) return;
		if (!struck) passing(mc);
		// Romper deja tiempo de sobra para caminar: se aprovecha para acercarse a los objetos.
		ItemMemory.Item near = struck ? nearest(mc, "de-camino", item -> item.collected < MAX_COLLECT_TICKS
			&& outOfPickup(player, item) && besides(lane, item, limit) && !postponed(mc, item)) : null;
		if (near != null) {
			collect(mc, near);
			return;
		}
		// Si se salió del carril a por un objeto y ya no alcanza nada, vuelve al eje.
		if (!struck && !pending.isEmpty() && lateral(lane, player.getX(), player.getZ()) > halfWidth(lane)) {
			if (gap(mc, lane, Math.signum(missing))) return;
			double x = lane.alongX() ? player.getX() : lane.axisCenter(), z = lane.alongX() ? lane.axisCenter() : player.getZ();
			clearWay(mc, x, z);
			stuck(mc, x, z);
			walk(mc, x, z);
			return;
		}
		// Hacia atrás solo si quedó algo pendiente que ya no se alcanza.
		if (missing > 0.1 || missing < -0.3 && (pending.isEmpty() || Miner.aim(player, pending.getFirst()) == null)) {
			double ahead = lane.dir() * (position + Math.signum(missing) * 1.5);
			double x = lane.alongX() ? ahead : lane.axisCenter();
			double z = lane.alongX() ? lane.axisCenter() : ahead;
			if (gap(mc, lane, Math.signum(missing))) return;
			if (!struck) {
				// Hacia atrás se cruzan tramos ya hechos, donde una veta puede haber puesto mineral.
				clearWay(mc, x, z);
				stuck(mc, x, z);
			}
			walk(mc, x, z);
		}
	}

	/**
	 * Sin nada propio al alcance, pica de camino lo que se rompa de un golpe en los tramos que faltan. Va antes de fijar
	 * las teclas, porque apuntar mueve el giro.
	 */
	private void passing(Game mc) {
		if (inspect || repairing || sectorEnd >= 0 || climbing() || miner.busy()) return;
		Game.Body player = mc.player();
		Vec3 eye = player.getEyePosition();
		double range = player.blockInteractionRange();
		List<LanePlan.Segment> segments = slices.get(slice).segments();
		List<BlockPos> near = segments.subList(segment, segments.size()).stream()
			.flatMap(lane -> within(lane.box(), eye, range))
			.distinct()
			.filter(pos -> new AABB(pos).distanceToSqr(eye) <= range * range && instant(mc, pos) && exposed(mc, eye, pos))
			.sorted(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(eye)))
			.toList();
		int[] rays = {PASSING_RAYS};
		int index = 0;
		for (BlockPos pos : near) {
			BlockHitResult hit = Miner.aimFrom(player, eye, pos, null, () -> rays[0]-- > 0);
			if (hit != null) {
				Choices.blocks("de-camino", eye, near, index, index, p -> Vec3.atCenterOf(p).distanceToSqr(eye));
				strike(mc, hit);
				return;
			}
			// Sin rayos, el resto queda sin evaluar.
			if (rays[0] < 0) break;
			index++;
		}
		Choices.blocks("de-camino", eye, near, -1, index, p -> Vec3.atCenterOf(p).distanceToSqr(eye));
	}

	/** Las casillas de la caja que quedan a `range` de los ojos por cada eje. La caja nunca baja del suelo de la pasada. */
	private static Stream<BlockPos> within(Area box, Vec3 eye, double range) {
		BlockPos from = BlockPos.containing(Math.max(box.minX(), eye.x - range - 1), Math.max(box.minY(), eye.y - range - 1),
			Math.max(box.minZ(), eye.z - range - 1));
		BlockPos to = BlockPos.containing(Math.min(box.maxX(), eye.x + range + 1), Math.min(box.maxY(), eye.y + range + 1),
			Math.min(box.maxZ(), eye.z + range + 1));
		// Con extremos cruzados `betweenClosed` devolvería bloques de fuera de la caja.
		if (from.getX() > to.getX() || from.getY() > to.getY() || from.getZ() > to.getZ()) return Stream.empty();
		return StreamSupport.stream(BlockPos.betweenClosed(from, to).spliterator(), false).map(BlockPos::immutable);
	}

	/** Piedra corriente que cae de un golpe con lo que se lleva en la mano: ni mineral, ni grava, ni arena. */
	private static boolean instant(Game mc, BlockPos pos) {
		BlockState state = mc.level().getBlockState(pos);
		if (state.isAir() || state.liquid()) return false;
		String name = state.typeHolder().getRegisteredName();
		return !Ores.ore(name) && !Ores.loose(name) && mc.player().destroyProgress(state, pos) >= 1;
	}

	/** El objeto está en un tramo que aún falta: se recogerá al pasar, salvo que esté por desaparecer. */
	private boolean ahead(ItemMemory.Item item) {
		return tick - item.firstSeen < OLD_ITEM_TICKS && later(BlockPos.containing(item.x, item.y + 0.1, item.z));
	}

	/** La casilla es de un tramo de esta slice que aún no se ha empezado. */
	private boolean later(BlockPos pos) {
		if (segment < 0 || slice >= slices.size() || sectorEnd >= 0) return false;
		List<LanePlan.Segment> segments = slices.get(slice).segments();
		return segments.subList(segment + 1, segments.size()).stream().anyMatch(lane -> lane.box().contains(pos));
	}

	/** Actualiza la memoria con lo que se ve al nivel del suelo de la pasada. */
	private void remember(Game mc) {
		Game.Body player = mc.player();
		for (ItemMemory.Item item : items.all()) {
			if (mc.level().drop(item.id) instanceof Game.Drop e && e.isAlive()) {
				items.see(e.getId(), e.getX(), e.getY(), e.getZ(), e.onGround(), tick);
			// Distancia real: desde el depósito, un objeto del fondo puede no verse y seguir ahí.
			} else if (player.position().distanceTo(new Vec3(item.x, item.y, item.z)) < FORGET_DISTANCE
				&& mc.level().hasChunkAt(BlockPos.containing(item.x, item.y, item.z))) {
				items.forget(item.id);
			}
		}
		double floor = floor();
		// Hasta arriba del área: los que aún caen también cuentan.
		int margin = team == area ? 0 : SECTOR_MARGIN;
		AABB zone = new AABB(Math.max(team.minX(), area.minX() - margin), floor - 0.5, Math.max(team.minZ(), area.minZ() - margin),
			Math.min(team.maxX(), area.maxX() + margin) + 1, area.maxY() + 1, Math.min(team.maxZ(), area.maxZ() + margin) + 1);
		see(mc, repaired ? zone.inflate(EMBEDDED, 0.5, EMBEDDED) : zone);
		for (BlockPos opening : openings) {
			see(mc, new AABB(opening.getX(), floor - 0.5, opening.getZ(), opening.getX() + 1, area.maxY() + 1, opening.getZ() + 1));
		}
	}

	private void see(Game mc, AABB zone) {
		for (Game.Drop e : mc.level().drops(zone)) {
			items.see(e.getId(), e.getX(), e.getY(), e.getZ(), e.onGround(), tick);
		}
	}

	private boolean inOpening(ItemMemory.Item item) {
		return openings.stream().anyMatch(o -> o.getX() == Mth.floor(item.x) && o.getZ() == Mth.floor(item.z));
	}

	/** Con la pared ya hecha, el cliente lo ve fuera del área y pegado a ella: ver `EMBEDDED`. */
	private boolean embedded(ItemMemory.Item item) {
		return repaired && !inAccess(item) && (item.x < area.minX() || item.x > area.maxX() + 1 || item.z < area.minZ() || item.z > area.maxZ() + 1)
			&& item.x > area.minX() - EMBEDDED && item.x < area.maxX() + 1 + EMBEDDED
			&& item.z > area.minZ() - EMBEDDED && item.z < area.maxZ() + 1 + EMBEDDED;
	}

	/**
	 * Hasta qué altura cuenta como posado en el suelo. Con la pared ya hecha no queda nada donde apoyarse más arriba:
	 * lo que el cliente vea alto ya cayó en el servidor. En los accesos sí puede estar alto.
	 */
	private double ceiling(ItemMemory.Item item, double floor) {
		return repaired && !inAccess(item) ? floor + JUMPING_REACH : floor + 1;
	}

	private boolean inAccess(ItemMemory.Item item) {
		return accesses.stream().anyMatch(a -> item.x > a.minX() - OVERHANG && item.x < a.maxX() + 1 + OVERHANG
			&& item.z > a.minZ() - OVERHANG && item.z < a.maxZ() + 1 + OVERHANG && item.y > a.minY() && item.y < a.maxY() + 1);
	}

	/** Se ve posado, o lleva tanto sin posarse que el cliente ya no sabe dónde está. */
	private boolean settled(ItemMemory.Item item) {
		return item.grounded || repaired && tick - item.firstSeen >= MAX_FALL_TICKS;
	}

	/** Hacia dónde ir a por un objeto: si cayó en una abertura o parece metido en la pared, hasta el borde del área, sin entrar. */
	private double targetX(ItemMemory.Item item) {
		return inOpening(item) || embedded(item) ? Math.clamp(item.x, area.minX() + 0.35, area.maxX() + 0.65) : item.x;
	}

	private double targetZ(ItemMemory.Item item) {
		return inOpening(item) || embedded(item) ? Math.clamp(item.z, area.minZ() + 0.35, area.maxZ() + 0.65) : item.z;
	}

	private int floor() {
		return slices.get(closing() ? closed * perPass : Math.min(slice, slices.size() - 1)).floorY();
	}

	/** El objeto más cercano de los que cumplen `scope`, posado en el suelo de la pasada, dentro del área y sin abandonar. */
	private ItemMemory.Item nearest(Game mc, String purpose, Predicate<ItemMemory.Item> scope) {
		double floor = floor();
		ItemMemory.Item found = items.all().stream()
			.filter(item -> collectable(mc, item, floor))
			.filter(scope)
			.min(Comparator.comparingDouble(item -> distance(mc.player(), item))).orElse(null);
		if (Decisions.on()) note(mc, purpose, scope, floor, found);
		return found;
	}

	/** Para la grabación: todos los recordados, y por qué no los demás. */
	private void note(Game mc, String purpose, Predicate<ItemMemory.Item> scope, double floor, ItemMemory.Item found) {
		List<ItemMemory.Item> all = items.all();
		if (all.isEmpty()) return;
		Game.Body player = mc.player();
		Decisions.Builder decision = Decisions.of("objeto", "mas-cercano@1").slot(purpose)
			.from(player.getX(), player.getY(), player.getZ()).en("para", purpose).en("repasando", wrapping())
			.en("suelo", floor).en("parcheado", repaired);
		for (int i = 0; i < all.size(); i++) {
			ItemMemory.Item item = all.get(i);
			Decisions.Candidate candidate = decision.candidate().id("id", item.id)
				.with("p", new double[] {item.x, item.y, item.z}).with("edad", tick - item.firstSeen)
				.with("posado", item.grounded).with("intentos", item.collected).score(distance(player, item), i);
			if (item == found) decision.chose(candidate).ref("objeto:" + item.id);
			else if (item.abandoned) candidate.discard("abandonado");
			else if (!settled(item)) candidate.discard("sin posarse");
			else if (!(item.y > floor - (repaired ? 1.25 : 0.75) && item.y < ceiling(item, floor))) candidate.discard("fuera de altura");
			else if (!reachable(mc, item)) candidate.discard("inalcanzable");
			else if (!scope.test(item)) candidate.discard("fuera del criterio");
		}
		if (found == null) decision.none("ninguno que cumpla");
		decision.commit();
	}

	/**
	 * Con `BLOCKED_ITEM = dejar`, lo que tiene un bloque en el camino recto no se persigue durante el carril: queda para
	 * el repaso del final, cuando lo de en medio ya se picó.
	 */
	private boolean postponed(Game mc, ItemMemory.Item item) {
		if (!BLOCKED_ITEM.equals("dejar")) return false;
		Game.Body player = mc.player();
		double dx = targetX(item) - player.getX(), dz = targetZ(item) - player.getZ();
		double length = Math.hypot(dx, dz);
		// Basta con llegar hasta donde ya se recoge.
		for (double walked = 0.2; walked < length - PICKUP + 0.2; walked += 0.2) {
			double x = player.getX() + dx * walked / length, z = player.getZ() + dz * walked / length;
			if (!mc.level().noBlockCollision(new AABB(x - 0.3, player.getY() + 0.01, z - 0.3, x + 0.3, player.getY() + 1.8, z + 0.3))) {
				return true;
			}
		}
		return false;
	}

	private boolean collectable(Game mc, ItemMemory.Item item, double floor) {
		return !item.abandoned && settled(item) && item.y > floor - (repaired ? 1.25 : 0.75) && item.y < ceiling(item, floor)
			&& reachable(mc, item);
	}

	/** En el área o, por sectores, a poca distancia del actual, dentro del equipo y con suelo debajo. */
	private boolean reachable(Game mc, ItemMemory.Item item) {
		int floor = floor();
		BlockPos pos = BlockPos.containing(item.x, floor, item.z);
		Area sector = sector();
		if (inOpening(item)) return !mc.level().getBlockState(pos.below()).getCollisionShape(mc.level().blocks(), pos.below()).isEmpty();
		if (sector == null) return area.contains(pos);
		if (embedded(item)) {
			return item.x > sector.minX() - SECTOR_MARGIN && item.x < sector.maxX() + 1 + SECTOR_MARGIN
				&& item.z > sector.minZ() - SECTOR_MARGIN && item.z < sector.maxZ() + 1 + SECTOR_MARGIN;
		}
		// Lo que no se alcanza sin asomarse donde el vecino ya bajó es de quien trabaje en ese nivel.
		double reach = PICKUP - EDGE - 0.1;
		if (byTeam && (item.x < area.minX() - reach && lowered(mc, -1, item.z)
			|| item.x > area.maxX() + 1 + reach && lowered(mc, 1, item.z))) return false;
		if (!team.contains(pos) || pos.getX() < sector.minX() - SECTOR_MARGIN || pos.getX() > sector.maxX() + SECTOR_MARGIN
			|| pos.getZ() < sector.minZ() - SECTOR_MARGIN || pos.getZ() > sector.maxZ() + SECTOR_MARGIN) return false;
		BlockPos below = pos.below();
		return !mc.level().getBlockState(below).getCollisionShape(mc.level().blocks(), below).isEmpty();
	}

	/**
	 * Repaso de objetos y después de bloques: la veta de un vecino puede haber puesto mineral donde ya se había
	 * limpiado. Se repite hasta que ambos salgan limpios o se agote el tope.
	 */
	private void finishSector(Game mc, Area sector) {
		if (repairing) {
			activity = "pared";
			boolean done = repair.tick(mc);
			if (repair.takeActed()) wallActed = tick;
			if (!done) return;
			repairing = false;
			repaired = true;
			// Lo que haya salido de la pared se repasa con un tope nuevo.
			sectorEnd = tick;
		}
		Trace.state(Trace.Do.REPASO_MIRA);
		// Fuera del sector no vale el repaso: primero se termina y se vuelve.
		if (climbing() && climb(mc, sector)) return;
		boolean expired = tick - sectorEnd > SECTOR_END_TICKS;
		if (!expired && sweep(mc)) return;
		List<BlockPos> left = solid(mc, sector);
		// El agua que aún se retira no es algo que picar.
		if (repaired) left = left.stream().filter(pos -> !mc.level().getBlockState(pos).liquid()).toList();
		if (!expired && !left.isEmpty()) {
			clear(mc, left);
			return;
		}
		if (climb(mc, sector)) return;
		if (expired) {
			long objects = items.all().stream().filter(item -> reachable(mc, item)).count();
			BenchClient.LOGGER.warn("Repaso del sector {} sin terminar tras {} ticks: quedan {} bloques y {} objetos",
				slice, SECTOR_END_TICKS, left.size(), objects);
		}
		if (repair != null && !repaired) {
			repairing = true;
			return;
		}
		if (repaired) {
			// Revisión final, sin caminar: el interior y los objetos ya se miraron arriba en este mismo tick.
			if (tick - wallActed < SETTLED_WALL_TICKS) {
				Trace.state(Trace.Do.PARED_ESPERA);
				return;
			}
			if (repair.work(mc)) {
				if (wallRetries < WALL_RETRIES) {
					wallRetries++;
					repairing = true;
					return;
				}
				BenchClient.LOGGER.warn("La pared del sector {} sigue cambiando tras {} vueltas más", slice, WALL_RETRIES);
			}
			repair.verify(mc);
			report(mc, sector);
		}
		sectorEnd = -1;
		cleaning = false;
		onSectorEnd.run();
		onSector.accept(slice);
		// El sector acaba aquí aunque el último tramo no sea el actual.
		segment = slices.get(slice).segments().size() - 1;
		next();
		pause = pauseTicks;
	}

	/** La casilla pisable del acceso más cercana al objeto, que puede colgar del borde o estar metido en un escalón; o null. */
	private BlockPos stand(Game mc, Game.Drop item) {
		int y = Mth.floor(item.getY() + 0.1);
		BlockPos best = null;
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				BlockPos pos = new BlockPos(item.getBlockX() + dx, y, item.getBlockZ() + dz);
				boolean declared = accesses.stream().anyMatch(a -> a.contains(new Walls.Pos(pos.getX(), pos.getY(), pos.getZ())));
				if (!declared || !empty(mc, pos) || !empty(mc, pos.above()) || empty(mc, pos.below())) continue;
				if (best == null || flat(item, pos) < flat(item, best)) best = pos;
			}
		}
		return best;
	}

	private static double flat(Game.Drop item, BlockPos pos) {
		return Math.hypot(pos.getX() + 0.5 - item.getX(), pos.getZ() + 0.5 - item.getZ());
	}

	private static boolean empty(Game mc, BlockPos pos) {
		return mc.level().getBlockState(pos).getCollisionShape(mc.level().blocks(), pos).isEmpty();
	}

	private boolean climbing() {
		return climb != null || climbItem != null || climbed;
	}

	/** Va por los accesos a por lo caído en ellos, subiendo si es la rampa, y vuelve al sector. Devuelve false cuando no queda nada. */
	private boolean climb(Game mc, Area sector) {
		Game.Body player = mc.player();
		if (climb != null) {
			activity = "rampa";
			Trace.state(climbItem != null ? Trace.Do.OBJETO_FINAL_CAMINO : Trace.Do.MUEVE_VUELTA);
			if (climbItem != null) Trace.item(climbItem);
			try {
				if (!climb.tick(mc, null)) return true;
			} catch (IllegalStateException error) {
				// Sin poder volver no se sigue; sin poder llegar a un objeto, se deja.
				if (climbItem == null) throw error;
				if (!Travel.halt(mc)) return true;
				BenchClient.LOGGER.info("Sin camino hasta un objeto de un acceso: {}", error.getMessage());
			}
			climb = null;
			climbWait = SETTLE_TICKS;
			return true;
		}
		if (climbItem != null) {
			activity = "rampa";
			Trace.state(Trace.Do.OBJETO_FINAL_ESPERA);
			Trace.item(climbItem);
			if (climbWait-- > 0 && mc.level().hasEntity(climbItem)) return true;
			climbItem = null;
		}
		Game.Drop next = null;
		BlockPos goal = null;
		List<Game.Drop> found = Trace.on() ? new ArrayList<>() : null;
		// Los que se descartan, con el motivo; solo para la grabación.
		Map<Game.Drop, String> skipped = Decisions.on() ? new LinkedHashMap<>() : null;
		for (Walls.Cube access : accesses) {
			AABB zone = new AABB(access.minX() - OVERHANG, Math.max(access.minY(), sector.minY()), access.minZ() - OVERHANG,
				access.maxX() + 1 + OVERHANG, Math.min(access.maxY(), sector.maxY()) + 1, access.maxZ() + 1 + OVERHANG);
			for (Game.Drop item : mc.level().drops(zone)) {
				if (climbTried.contains(item.getId()) || !zone.contains(item.position())) {
					if (skipped != null) skipped.put(item, climbTried.contains(item.getId()) ? "ya intentado" : "fuera del acceso");
					continue;
				}
				// Lo que está en el suelo del sector ya lo recoge el repaso.
				if (sector.contains(item.blockPosition()) && item.getY() < sector.minY() + 0.9) {
					if (skipped != null) skipped.put(item, "se recoge desde el sector");
					continue;
				}
				BlockPos stand = stand(mc, item);
				if (stand == null) {
					if (skipped != null) skipped.put(item, "sin dónde pararse");
					continue;
				}
				if (found != null) found.add(item);
				if (next == null || player.distanceToSqr(item) < player.distanceToSqr(next)) {
					next = item;
					goal = stand;
				}
			}
		}
		if (skipped != null) noteAccess(player, found, skipped, next);
		if (next != null) {
			climbTried.add(next.getId());
			climbItem = next.getId();
			climbed = true;
			climb = new Travel(goal.getX() + 0.5, goal.getY(), goal.getZ() + 0.5);
			Trace.state(Trace.Do.OBJETO_FINAL_CAMINO);
			Trace.item(climbItem);
			if (Trace.chooses("objeto", climbItem)) {
				Game.Drop chosen = next;
				Trace.choice("objeto", new double[] {chosen.getX(), chosen.getY(), chosen.getZ()},
					found.stream().filter(other -> other.getId() != chosen.getId()).distinct()
						.map(other -> new double[] {other.getX(), other.getY(), other.getZ()}).toList(),
					player.getX(), player.getY(), player.getZ());
			}
			return true;
		}
		if (!climbed) return false;
		climbed = false;
		Trace.state(Trace.Do.MUEVE_VUELTA);
		climb = new Travel(Math.clamp(player.getX(), sector.minX() + 0.5, sector.maxX() + 0.5), sector.minY(),
			Math.clamp(player.getZ(), sector.minZ() + 0.5, sector.maxZ() + 0.5));
		return true;
	}

	/** Los objetos que el cliente aún ve junto al sector al darlo por terminado, para poder explicar un resto. */
	private static void noteAccess(Game.Body player, List<Game.Drop> found, Map<Game.Drop, String> skipped, Game.Drop chosen) {
		List<Game.Drop> all = new ArrayList<>(found);
		all.addAll(skipped.keySet());
		if (all.isEmpty()) return;
		Decisions.Builder decision = Decisions.of("objeto", "mas-cercano@1").slot("acceso")
			.from(player.getX(), player.getY(), player.getZ()).en("para", "acceso");
		for (Game.Drop item : all.stream().distinct().toList()) {
			Decisions.Candidate candidate = decision.candidate().id("id", item.getId())
				.with("p", new double[] {item.getX(), item.getY(), item.getZ()}).score(player.distanceToSqr(item));
			if (item == chosen) decision.chose(candidate).ref("objeto:" + item.getId());
			else if (!found.contains(item)) candidate.discard(skipped.get(item));
		}
		if (chosen == null) decision.none("ninguno que cumpla");
		decision.commit();
	}

	private void report(Game mc, Area sector) {
		AABB zone = new AABB(sector.minX() - 2, sector.minY() - 2, sector.minZ() - 2, sector.maxX() + 3, sector.maxY() + 2, sector.maxZ() + 3);
		for (Game.Drop e : mc.level().drops(zone)) {
			BenchClient.LOGGER.info("Queda junto al sector: {} en {} {} {}, posado {}", e.getItem(), e.getX(), e.getY(), e.getZ(), e.onGround());
		}
	}

	/** Lo que no es aire en la caja, de lo más cercano a lo más lejano. */
	private static List<BlockPos> solid(Game mc, Area box) {
		Vec3 eye = mc.player().getEyePosition();
		return StreamSupport.stream(BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()).spliterator(), false)
			.filter(pos -> !mc.level().getBlockState(pos).isAir())
			.map(BlockPos::immutable)
			.sorted(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(eye)))
			.toList();
	}

	/**
	 * Camina hacia el punto. Si cae en la franja de un vecino, primero se alinea en Z dentro del sector propio y
	 * luego entra en X; para volver, primero deshace el camino en X.
	 */
	private void moveTo(Game mc, double x, double z) {
		Game.Body player = mc.player();
		Area sector = sector();
		if (sector != null) {
			double min = sector.minX() + 0.5;
			double max = sector.maxX() + 0.5;
			boolean out = player.getX() < sector.minX() || player.getX() > sector.maxX() + 1;
			boolean targetOut = x < sector.minX() || x > sector.maxX() + 1;
			double row = targetOut ? Math.clamp(z, sector.minZ() + 0.5, sector.maxZ() + 0.5) : z;
			if (out && Math.abs(player.getZ() - row) > 0.6 && Math.hypot(x - player.getX(), z - player.getZ()) > 2) {
				x = Math.clamp(player.getX(), min, max);
				z = player.getZ();
			} else if (!out && targetOut && Math.abs(player.getZ() - row) > 0.6) {
				x = Math.clamp(player.getX(), min, max);
				z = row;
			}
		}
		x = safeX(mc, x, z);
		clearWay(mc, x, z);
		stuck(mc, x, z);
		if (gapTowards(mc, x, z)) return;
		if (activity.equals("sin objetivo")) activity = "avanza";
		if (!passed && Math.hypot(x - player.getX(), z - player.getZ()) > 1.5) Walker.sprintTowards(mc, x, z);
		else Walker.towards(mc, x, z);
	}

	/** Queda a menos de `reach` algo que cae o que aún no se puede recoger. */
	private boolean settling(Game mc, double reach, Predicate<ItemMemory.Item> scope) {
		return items.all().stream().filter(scope).anyMatch(item -> {
			int age = tick - item.firstSeen;
			boolean waits = !item.abandoned && distance(mc.player(), item) < reach && (age < SETTLE_TICKS || !item.grounded && age < MAX_FALL_TICKS)
				&& reachable(mc, item);
			if (waits) Trace.item(item.id);
			return waits;
		});
	}

	/**
	 * Repaso de todo lo recordado, se vea o no, siempre hacia lo más cercano. Devuelve false cuando no queda nada
	 * o solo lo abandonado dos veces.
	 */
	private boolean sweep(Game mc) {
		ItemMemory.Item left = nearest(mc, "repaso-lejos", item -> outOfPickup(mc.player(), item));
		// Lo que ya está al lado se espera: el servidor tarda un viaje de red en entregarlo.
		boolean close = left == null;
		if (left == null) left = nearest(mc, "repaso-cerca", item -> true);
		if (left == null) {
			if (!settling(mc, Double.POSITIVE_INFINITY, item -> true)) return items.retry();
			chasing();
			Trace.state(objectWait());
			return true;
		}
		fetch(mc, left);
		// Al lado ya: se está esperando a que lo entreguen.
		if (close) Trace.state(objectWait());
		return true;
	}

	private static double distance(Game.Body player, ItemMemory.Item item) {
		return Math.hypot(item.x - player.getX(), item.z - player.getZ());
	}

	private boolean outOfPickup(Game.Body player, ItemMemory.Item item) {
		return Math.abs(item.x - player.getX()) > PICKUP || Math.abs(item.z - player.getZ()) > PICKUP;
	}

	private boolean besides(LanePlan.Segment lane, ItemMemory.Item item, double limit) {
		double along = lane.along(item.x, item.z);
		if (along < limit - MAX_BACKTRACK) return false;
		// Dentro del carril no hace falta tope: más adelante del frente todavía no hay huecos.
		if (lane.box().contains(BlockPos.containing(item.x, item.y + 0.1, item.z))) return true;
		return along <= limit + MAX_AHEAD && lateral(lane, item.x, item.z) <= halfWidth(lane) + SIDE_REACH;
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
	private void collect(Game mc, ItemMemory.Item item) {
		item.collected++;
		chasing();
		chase(mc, item);
		Walker.towards(mc, safeX(mc, targetX(item), targetZ(item)), targetZ(item));
	}

	/** Va a por un objeto sin nada que romper, cruzando solo lo ya despejado. */
	private void fetch(Game mc, ItemMemory.Item item) {
		String reason = items.fetching(item, distance(mc.player(), item), tick);
		if (reason != null) {
			abandoned++;
			Decisions.gone("objeto:" + item.id, Decisions.End.ABANDONO, reason);
			BenchClient.LOGGER.info("Objeto abandonado en {} {} {}: {} (tick {})", item.x, item.y, item.z, reason, tick);
			return;
		}
		if (embedded(item) && !item.reported) {
			item.reported = true;
			BenchClient.LOGGER.info("Objeto metido en la pared según el cliente: {} {} {}", item.x, item.y, item.z);
		}
		chasing();
		chase(mc, item);
		double x = targetX(item);
		double z = targetZ(item);
		if (sector() != null) {
			moveTo(mc, x, z);
			// Medio metido en la pared, el juego lo deja flotando a su altura y no cae nunca: se alcanza saltando.
			if (repaired && item.y - mc.player().getY() > STANDING_REACH && Math.hypot(x - mc.player().getX(), z - mc.player().getZ()) < 0.6) Walker.jump(mc);
			return;
		}
		if (gapTowards(mc, x, z)) return;
		if (!passed && outOfPickup(mc.player(), item)) Walker.sprintTowards(mc, x, z);
		else Walker.towards(mc, x, z);
	}

	private void chasing() {
		if (activity.equals("sin objetivo")) activity = "recoge";
	}

	private void chase(Game mc, ItemMemory.Item item) {
		if (!Trace.on()) return;
		Trace.state(objectWalk());
		Trace.item(item.id);
		if (!Trace.chooses("objeto", item.id)) return;
		// Todo lo recogible, sin el filtro de quien eligió: ese criterio es lo que se mide. Lo de al lado ya viene solo.
		double floor = floor();
		Trace.choice("objeto", new double[] {item.x, item.y, item.z},
			items.all().stream().filter(other -> other != item && collectable(mc, other, floor) && outOfPickup(mc.player(), other))
				.map(other -> new double[] {other.x, other.y, other.z}).toList(),
			mc.player().getX(), mc.player().getY(), mc.player().getZ());
	}

	/**
	 * Pica lo del propio sector que corta el paso en línea recta: una veta puede poner mineral en un tramo ya hecho, y
	 * andar contra él no lleva a ningún sitio. Va antes de fijar las teclas, porque apuntar mueve el giro.
	 */
	private void clearWay(Game mc, double x, double z) {
		if (passed || miner.busy()) return;
		Game.Body player = mc.player();
		double dx = x - player.getX(), dz = z - player.getZ();
		double length = Math.hypot(dx, dz);
		if (length < 1e-6) return;
		Area own = sector() == null ? area : sector();
		double y = player.getY() + 0.01;
		for (double walked = 0.2; walked <= Math.min(length, WAY_AHEAD); walked += 0.2) {
			double ax = player.getX() + dx * walked / length, az = player.getZ() + dz * walked / length;
			AABB body = new AABB(ax - 0.3, y, az - 0.3, ax + 0.3, y + 1.79, az + 0.3);
			if (mc.level().noBlockCollision(body)) continue;
			List<BlockPos> blocking = StreamSupport.stream(BlockPos.betweenClosed(BlockPos.containing(body.minX, body.minY, body.minZ),
					BlockPos.containing(body.maxX, body.maxY, body.maxZ)).spliterator(), false)
				.filter(pos -> own.contains(pos) && pos.getY() >= floor() && !empty(mc, pos)).map(BlockPos::immutable)
				.sorted(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(player.getEyePosition()))).toList();
			int index = 0;
			for (BlockPos pos : blocking) {
				BlockHitResult hit = Miner.aim(player, pos);
				if (hit != null) {
					Choices.blocks("estorbo", player.getEyePosition(), blocking, index, index + 1);
					strike(mc, hit);
					return;
				}
				index++;
			}
			if (!blocking.isEmpty()) return;
		}
	}

	/** Lleva `STUCK_TICKS` seguidos pidiendo andar sin moverse del sitio. Lo deja escrito y vuelve a contar. */
	private boolean stuck(Game mc, double x, double z) {
		Game.Body player = mc.player();
		boolean moved = Math.hypot(player.getX() - stuckX, player.getZ() - stuckZ) > 0.3;
		// Picar o esperar entre medias también es otra cosa.
		if (moved || tick - stuckAt > 5 || Math.hypot(x - player.getX(), z - player.getZ()) < 0.3) {
			stuckX = player.getX();
			stuckZ = player.getZ();
			stuckSince = tick;
		}
		stuckAt = tick;
		if (tick - stuckSince < STUCK_TICKS) return false;
		stuckSince = tick;
		Decisions.end("carril", Decisions.End.ABANDONO, "sin avanzar");
		BenchClient.LOGGER.warn("Sin avanzar {} ticks en {} {} hacia {} {} (sector {}, tramo {}, tick {})", STUCK_TICKS, player.getX(),
			player.getZ(), x, z, slice, segment, tick);
		return true;
	}

	/** Tras un desvío, vuelve al punto donde termina el carril. */
	private void goBack(Game mc, LanePlan.Segment lane) {
		double end = lane.dir() * lane.endCenter();
		double z = lane.alongX() ? lane.axisCenter() : end;
		double x = safeX(mc, lane.alongX() ? end : lane.axisCenter(), z);
		clearWay(mc, x, z);
		if (stuck(mc, x, z)) {
			// Seguir con el tramo siguiente saca de aquí; lo que quede lo pica el repaso del sector.
			cleaning = false;
			next();
			return;
		}
		if (gapTowards(mc, x, z)) return;
		if (!passed && Math.hypot(x - mc.player().getX(), z - mc.player().getZ()) > 1.5) {
			if (activity.equals("sin objetivo")) activity = "avanza";
			Walker.sprintTowards(mc, x, z);
		} else {
			walk(mc, x, z);
		}
	}

	private List<BlockPos> pending(Game mc, LanePlan.Segment lane, Game.Body player) {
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
			.filter(pos -> !mc.level().getBlockState(pos).isAir())
			.map(BlockPos::immutable)
			.sorted(Comparator.<BlockPos>comparingDouble(lane::nearFace).thenComparingInt(pos -> -pos.getY()))
			.toList();
	}

	/**
	 * El suelo pertenece a la pasada siguiente y debe estar entero. Si falta se espera sin avanzar: suele ser un vecino que
	 * sacó un mineral y lo va a tapar.
	 */
	private boolean gap(Game mc, LanePlan.Segment lane, double sense) {
		double step = lane.dir() * sense * 0.8;
		BlockPos below = BlockPos.containing(mc.player().getX() + (lane.alongX() ? step : 0), mc.player().getY() - 0.5,
			mc.player().getZ() + (lane.alongX() ? 0 : step));
		return gap(mc, below);
	}

	private boolean gapTowards(Game mc, double x, double z) {
		double dx = x - mc.player().getX();
		double dz = z - mc.player().getZ();
		double scale = Math.min(1, 0.8 / Math.max(Math.hypot(dx, dz), 1e-6));
		return gap(mc, BlockPos.containing(mc.player().getX() + dx * scale, mc.player().getY() - 0.5, mc.player().getZ() + dz * scale));
	}

	private boolean gap(Game mc, BlockPos below) {
		if (!mc.level().getBlockState(below).getCollisionShape(mc.level().blocks(), below).isEmpty()) return false;
		if (tick - gapAt > 5) {
			gapSince = tick;
			BenchClient.LOGGER.info("Falta el suelo en {}, se espera a que lo tapen (sector {}, tramo {}, tick {})", below.toShortString(), slice, segment, tick);
		}
		gapAt = tick;
		if (tick - gapSince >= GAP_TICKS) throw new IllegalStateException("Falta el suelo en " + below.toShortString());
		Trace.state(Trace.Do.ESPERA_OTRO);
		Walker.stop(mc);
		return true;
	}

	private void next() {
		Decisions.end("carril", Decisions.End.HECHO, null);
		if (++segment < slices.get(slice).segments().size()) return;
		segment = -1;
		slice++;
		items.newPass();
		if (byTeam && slice % perPass == 0) onPass.accept(slice / perPass - 1);
	}

	private void strike(Game mc, BlockHitResult hit) {
		if (activity.equals("sin objetivo")) activity = "pica";
		Trace.block(hit.getBlockPos().getX(), hit.getBlockPos().getY(), hit.getBlockPos().getZ());
		if (Miner.exhausted(mc.player())) return;
		if (!mayStrike.getAsBoolean()) {
			Trace.state(Trace.Do.MINA_RITMO);
			return;
		}
		miner.start(mc, hit);
		passed = true;
		recent.add(new Broken(hit.getBlockPos().immutable(), tick));
	}

	private void walk(Game mc, double x, double z) {
		if (activity.equals("sin objetivo")) activity = "avanza";
		Walker.towards(mc, safeX(mc, x, z), z);
	}

	/** Terminó de repasar o está esperando una orden del runner. */
	boolean waitingOrder() {
		return activity.equals("espera");
	}

	@Override
	public String activity(Game mc) {
		return activity;
	}

	@Override
	public int abandoned() {
		return abandoned;
	}

	@Override
	public boolean finished() {
		return finished;
	}

	@Override
	public void stop(Game mc) {
		Walker.stop(mc);
		miner.stop(mc);
		if (repair != null) repair.release(mc);
		if (climb != null) climbed = true;
		climb = null;
	}
}
