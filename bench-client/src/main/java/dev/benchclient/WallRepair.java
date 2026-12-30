package dev.benchclient;

import dev.benchclient.core.Params;
import java.util.Map;
import java.util.HashMap;
import java.util.LinkedHashMap;
import dev.benchclient.core.Decisions;
import dev.benchclient.core.Ores;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Walls;
import dev.benchclient.core.Walls.Pos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Hace en el juego los pasos que decide `Walls`: acercarse sin salir del sector, picar, recoger y poner piedra. Una
 * cosa por tick. Corre dentro del repaso final del sector, con el área ya vacía.
 */
final class WallRepair {
	/** Entre dos bloques puestos, el ritmo del clic mantenido de un jugador: no se mandan más paquetes que él. */
	private final int PLACE_TICKS;
	/** Antes de repetir una casilla que el servidor deshizo: da tiempo a que se aparte lo que la ocupaba. */
	private final int RETRY_TICKS;
	/** Medio segundo por objeto parado a su lado, o sin poder acercarse; lo que no se deje, lo recoge el repaso. */
	private final int COLLECT_TICKS;
	/** Solo se va a por lo que ya se puede recoger y está a mano: lo recién soltado no se espera. */
	private static final int PICKABLE_AGE = 10;
	private final double COLLECT_REACH;
	/** Tope de toda una recogida. */
	private final int COLLECT_LIMIT;
	/** Desde el borde del sector, lo más lejos que se recoge, y lo más alto sobre el suelo. */
	private final double GRAB;
	private final double GRAB_HEIGHT;
	/** Tope para llegar a un punto desde el que intentarlo. */
	private final int WALK_TICKS;
	/** Ticks apartándose del hueco que se va a tapar; con tope, por si algo no lo deja. */
	private int leaving;
	/** Casillas que ya gastaron una vuelta de puntos sin alcanzarse. */
	private final Set<Pos> missed = new HashSet<>();
	/** Ticks esperando a que otro jugador se quite del hueco, y su tope. */
	private int waited;
	private final int WAIT_TICKS;
	private final double ARRIVED;
	/** El jugador no se acerca a menos de esto del borde del sector. */
	private final double INSET;
	/** Ni a menos de esto del centro de un hueco del suelo. */
	private final double CLEAR_OF_PIT;

	private final Area sector;
	private final Walls walls;
	private final Miner miner;
	private final BooleanSupplier pace;
	/** El paso en curso, o null. */
	private Walls.Step step;
	/** Puntos que faltan por probar para el paso en curso. */
	private final List<Vec3> stands = new ArrayList<>();
	private Vec3 stand;
	private Travel travel;
	private int walking;
	/** Ticks trabajando en la pared, y en cuál se puso el último bloque. */
	private int ticks;
	private int placedAt;
	/** En este tick se picó o se puso algo. */
	private boolean acted;
	private int collecting;
	/** Objetos que no se dejaron coger, y ticks intentando el actual. */
	private final Set<Integer> skipped = new HashSet<>();
	private int grabbing;
	/** Casilla de la barra que tenía el pico, o −1 si no se ha cambiado. */
	private int tool = -1;
	/** Para la grabación: lo que contestó cada punto del último cálculo (null: no se miró), y los que ni se probaron. */
	private final Map<Vec3, Boolean> evaluated = new LinkedHashMap<>();
	private final Map<Vec3, String> rejected = new LinkedHashMap<>();
	private boolean needsStone;
	private boolean warned;

	WallRepair(Area sector, Walls walls, Miner miner, BooleanSupplier pace) {
		this(Params.DEFAULT, sector, walls, miner, pace);
	}

	WallRepair(Params params, Area sector, Walls walls, Miner miner, BooleanSupplier pace) {
		PLACE_TICKS = params.integer("WallRepair.PLACE_TICKS");
		placedAt = -PLACE_TICKS;
		RETRY_TICKS = params.integer("WallRepair.RETRY_TICKS");
		COLLECT_TICKS = params.integer("WallRepair.COLLECT_TICKS");
		COLLECT_REACH = params.real("WallRepair.COLLECT_REACH");
		COLLECT_LIMIT = params.integer("WallRepair.COLLECT_LIMIT");
		GRAB = params.real("WallRepair.GRAB");
		GRAB_HEIGHT = params.real("WallRepair.GRAB_HEIGHT");
		WALK_TICKS = params.integer("WallRepair.WALK_TICKS");
		WAIT_TICKS = params.integer("WallRepair.WAIT_TICKS");
		ARRIVED = params.real("WallRepair.ARRIVED");
		INSET = params.real("WallRepair.INSET");
		CLEAR_OF_PIT = params.real("WallRepair.CLEAR_OF_PIT");
		this.sector = sector;
		this.walls = walls;
		this.miner = miner;
		this.pace = pace;
	}

	/** Falta piedra para seguir. */
	boolean needsStone() {
		return needsStone;
	}

	/** Antes de irse al depósito se termina de parchar, salvo que no haya con qué. */
	boolean busy() {
		return !needsStone;
	}

	/** Al soltar el control: lo que se estaba haciendo se vuelve a decidir al retomar. */
	void release(Game mc) {
		step = null;
		travel = null;
		stands.clear();
		stand = null;
		collecting = 0;
		if (mc.player() != null && tool >= 0) mc.player().getInventory().setSelectedSlot(tool);
		tool = -1;
	}

	/** Desde la última consulta se picó o se puso algo. */
	boolean takeActed() {
		boolean taken = acted;
		acted = false;
		return taken;
	}

	/** Queda algo que picar o tapar en la pared del sector. */
	boolean work(Game mc) {
		return walls.work(p -> cell(mc, p));
	}

	/** Se llama con la pared dada por hecha: ahí no puede quedar nada a la vista. */
	void verify(Game mc) {
		Pos left = Walls.pending(p -> cell(mc, p), walls.surface());
		if (left != null) throw new IllegalStateException("No se pudo dejar bien la pared en " + left.x() + " " + left.y() + " " + left.z());
	}

	/** Un tick; devuelve true cuando no queda nada por hacer en la pared del sector. */
	boolean tick(Game mc) {
		Game.Body player = mc.player();
		ticks++;
		Trace.wall();
		Trace.state(Trace.Do.PARED_BUSCA);
		if (step == null) decide(mc);
		// Sin nada que recoger no se gasta el tick: se sigue con lo que venga.
		if (step instanceof Walls.Step.Collect && !collect(mc)) decide(mc);
		needsStone = step instanceof Walls.Step.NeedStone;
		switch (step) {
			case Walls.Step.Mine(Pos p) -> mine(mc, p);
			case Walls.Step.Fill(Pos p) -> fill(mc, p);
			// Ya se atendió arriba.
			case Walls.Step.Collect collect -> {}
			// Se vuelve a preguntar: la piedra puede llegar.
			case Walls.Step.NeedStone need -> {
				step = null;
				Trace.state(Trace.Do.ESPERA_OTRO);
				restore(player);
			}
			case Walls.Step.Done done -> {
				step = null;
				return !restore(player);
			}
		}
		return false;
	}

	private void decide(Game mc) {
		Game.Body player = mc.player();
		step = walls.next(p -> cell(mc, p), stoneSlot(player) >= 0, pos(player.blockPosition()));
		stands.clear();
		stand = null;
		travel = null;
		walking = 0;
		if (walls.capped() && !warned) {
			warned = true;
			BenchClient.LOGGER.warn("Un hueco de la pared llegó a 64 bloques: se deja el resto");
		}
	}

	private void mine(Game mc, Pos p) {
		Game.Body player = mc.player();
		// Con la piedra en la mano se picaría a mano.
		if (restore(player)) return;
		BlockPos pos = block(p);
		Walls.Cell cell = cell(mc, p);
		// Cambió mientras se acercaba (cayó grava, llegó agua): se vuelve a decidir.
		if (cell != Walls.Cell.ORE && cell != Walls.Cell.LOOSE) {
			step = null;
			return;
		}
		BlockHitResult hit = overPit(player, p) ? null : Miner.aim(player, pos);
		if (hit == null) {
			approach(mc, p, eye -> Miner.aimFrom(player, eye, pos, null) != null);
			return;
		}
		Trace.block(pos.getX(), pos.getY(), pos.getZ());
		if (!arrived(mc) || !pace.getAsBoolean()) {
			Trace.state(Trace.Do.PARED_ESPERA);
			return;
		}
		miner.permit(pos);
		boolean broken = miner.start(mc, hit);
		// Sin pico no se empieza, y eso no cuenta como intento.
		if (broken || miner.busy()) {
			walls.broke(p, cell == Walls.Cell.ORE);
			acted = true;
		}
		step = null;
	}

	private void fill(Game mc, Pos p) {
		Game.Body player = mc.player();
		int slot = stoneSlot(player);
		Walls.Cell cell = cell(mc, p);
		if (slot < 0 || cell != Walls.Cell.HOLE && cell != Walls.Cell.FLUID) {
			step = null;
			return;
		}
		Trace.state(Trace.Do.PARED_PARCHA);
		Trace.block(p.x(), p.y(), p.z());
		Inventory inventory = player.getInventory();
		if (!Inventory.isHotbarSlot(slot)) {
			// Un clic: se intercambia con una casilla de la barra que no tenga herramienta.
			int free = spare(inventory);
			if (free < 0) step = null;
			else mc.gameMode().handleContainerInput(player.inventoryId(), slot, free, ContainerInput.SWAP, player);
			return;
		}
		if (inventory.getSelectedSlot() != slot) {
			if (tool < 0) tool = inventory.getSelectedSlot();
			inventory.setSelectedSlot(slot);
			return;
		}
		BlockHitResult hit = overPit(player, p) ? null : against(mc, player.getEyePosition(), block(p));
		if (hit == null) {
			approach(mc, p, eye -> against(mc, eye, block(p)) != null);
			return;
		}
		if (!arrived(mc)) return;
		if (inside(player, p) && ++leaving < WALK_TICKS) {
			// La inercia lo dejó asomado al hueco: el juego no pone un bloque donde hay un cuerpo.
			Trace.state(Trace.Do.PARED_CAMINO);
			Walker.towards(mc, Math.clamp(player.getX(), sector.minX() + INSET, sector.maxX() + 1 - INSET),
				Math.clamp(player.getZ(), sector.minZ() + INSET, sector.maxZ() + 1 - INSET));
			return;
		}
		if (mc.level().players().stream().anyMatch(other -> !other.isSpectator()
			&& inside(other.position().x, other.position().y, other.position().z, p)) && ++waited < WAIT_TICKS) {
			// Otro worker está encima del hueco: el juego no aceptaría la piedra hasta que se quite.
			Trace.state(Trace.Do.PARED_ESPERA);
			return;
		}
		if (ticks - placedAt < (walls.undone(p) ? RETRY_TICKS : PLACE_TICKS)) {
			Trace.state(Trace.Do.PARED_ESPERA);
			return;
		}
		Miner.look(player, hit.getLocation());
		mc.gameMode().useItemOn(player, InteractionHand.MAIN_HAND, hit);
		player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
		walls.placed(p);
		placedAt = ticks;
		leaving = 0;
		waited = 0;
		acted = true;
		step = null;
	}

	/** El cuerpo del jugador ocupa parte de la casilla. */
	private static boolean inside(Game.Body player, Pos p) {
		return inside(player.getX(), player.getY(), player.getZ(), p);
	}

	private static boolean inside(double x, double y, double z, Pos p) {
		return x + 0.3 > p.x() && x - 0.3 < p.x() + 1 && z + 0.3 > p.z() && z - 0.3 < p.z() + 1 && y + 1.8 > p.y() && y < p.y() + 1;
	}

	/** La cara de un bloque vecino que, al pulsarla, pone el nuevo en `pos`; null si no se ve ninguna. */
	static BlockHitResult against(Game mc, Vec3 eye, BlockPos pos) {
		for (Direction side : Direction.values()) {
			BlockPos neighbor = pos.relative(side);
			BlockState state = mc.level().getBlockState(neighbor);
			// Sobre un cofre se abriría en vez de poner.
			if (state.hasBlockEntity() || state.getCollisionShape(mc.level().blocks(), neighbor).isEmpty()) continue;
			BlockHitResult hit = Miner.aimFrom(mc.player(), eye, neighbor, side.getOpposite());
			if (hit != null) return hit;
		}
		return null;
	}

	/** Ya se puede actuar desde aquí: se suelta a Baritone, si estaba llevando al jugador. */
	private boolean arrived(Game mc) {
		if (travel == null) return true;
		if (!Travel.halt(mc)) return false;
		travel = null;
		return true;
	}

	/** Camina hacia el siguiente punto desde el que `sees` dice que se llega; sin ninguno, se da por imposible. */
	private void approach(Game mc, Pos target, Predicate<Vec3> sees) {
		Game.Body player = mc.player();
		Trace.state(Trace.Do.PARED_CAMINO);
		Trace.block(target.x(), target.y(), target.z());
		if (stand != null) {
			boolean arrived;
			if (travel != null) {
				try {
					arrived = travel.tick(mc, null);
				} catch (IllegalStateException error) {
					BenchClient.LOGGER.info("Sin camino hasta un punto de la pared: {}", error.getMessage());
					arrived = true;
					walking = WALK_TICKS;
				}
			} else {
				arrived = Math.hypot(stand.x - player.getX(), stand.z - player.getZ()) < ARRIVED;
				if (!arrived) Walker.towards(mc, stand.x, stand.z);
			}
			// Llegado y sin verlo (quien llama ya lo intentó en este tick), o sin llegar a tiempo: al siguiente.
			if (!arrived && ++walking < WALK_TICKS) return;
			if (travel != null && !Travel.halt(mc)) return;
			travel = null;
			stand = null;
			return;
		}
		if (stands.isEmpty() && walking == 0) {
			double eye = player.getEyeY() - player.getY();
			// Lo que contestó cada punto probado; los que quedan tras el cuarto válido no se miran.
			evaluated.clear();
			rejected.clear();
			Map<Vec3, Boolean> seen = Decisions.on() ? new HashMap<>() : null;
			List<Vec3> all = stands(mc, target);
			stands.addAll(all.stream().filter(v -> {
				boolean visible = sees.test(new Vec3(v.x, sector.minY() + eye, v.z));
				if (seen != null) seen.put(v, visible);
				return visible;
			}).limit(4).toList());
			if (seen != null) for (Vec3 v : all) evaluated.put(v, seen.get(v));
		}
		if (stands.isEmpty() && walking > 0 && missed.add(target)) {
			// Se fue a puntos que en teoría valían y no se vio por poco: una segunda vuelta, desde donde está ahora.
			BenchClient.LOGGER.info("Se probaron los puntos y no se alcanzó; se intenta otra vez: {} {} {}", target.x(), target.y(), target.z());
			walking = 0;
			step = null;
			return;
		}
		if (stands.isEmpty()) {
			if (Decisions.on()) noteStands(player, target, null);
			Decisions.gone(Choices.ref(block(target)), Decisions.End.IMPOSIBLE, "sin punto desde el que se vea");
			walls.unreachable(target);
			Trace.state(Trace.Do.PARED_BUSCA);
			BenchClient.LOGGER.info("Sin alcance desde el sector, se deja: {} en {} {} {}", cell(mc, target), target.x(), target.y(), target.z());
			walking = 0;
			step = null;
			return;
		}
		stand = stands.removeFirst();
		if (Trace.on()) notePoint(player);
		if (Decisions.on()) noteStands(player, target, stand);
		walking = 1;
		boolean clear = straight(mc, stand);
		if (Decisions.on()) noteRoute(player, stand, clear);
		if (!clear) travel = new Travel(stand.x, sector.minY(), stand.z);
	}

	/** Para la grabación: los puntos en el orden en que se prueban. */
	private void noteStands(Game.Body player, Pos target, Vec3 chosen) {
		Decisions.Builder decision = Decisions.of("punto", "cercano-que-ve@1").from(player.getX(), player.getY(), player.getZ())
			.en("objetivo", new int[] {target.x(), target.y(), target.z()});
		int order = 0;
		for (var entry : evaluated.entrySet()) {
			Vec3 v = entry.getKey();
			Decisions.Candidate candidate = decision.candidate().id("p", new double[] {v.x, sector.minY(), v.z}).score(order++);
			if (v.equals(chosen)) decision.chose(candidate);
			else if (entry.getValue() == null) candidate.discard("sin evaluar");
			else if (!entry.getValue()) candidate.discard("no se ve");
			else if (!stands.contains(v)) candidate.discard("ya probado");
		}
		for (var entry : rejected.entrySet()) {
			Vec3 v = entry.getKey();
			decision.candidate().id("p", new double[] {v.x, sector.minY(), v.z}).discard(entry.getValue());
		}
		if (chosen == null) decision.none("ningún punto ve la casilla");
		decision.commit();
	}

	/** En línea recta si no se cruza un hueco; si no, Baritone. */
	private void noteRoute(Game.Body player, Vec3 to, boolean straight) {
		Decisions.Builder decision = Decisions.of("ruta", "recta-si-hay-suelo@1").slot("pared")
			.from(player.getX(), player.getY(), player.getZ()).en("destino", new double[] {to.x, sector.minY(), to.z});
		Decisions.Candidate line = decision.candidate().id("ruta", "recta").score(0);
		Decisions.Candidate baritone = decision.candidate().id("ruta", "baritone").score(1);
		if (straight) {
			decision.chose(line);
			baritone.discard("sin evaluar");
		} else {
			decision.chose(baritone);
			line.discard("cruza un hueco del suelo o un bloque");
		}
		decision.commit();
	}

	/** Para la traza: el punto elegido y los que quedan por probar. */
	private void notePoint(Game.Body player) {
		if (!Trace.chooses("punto", stand)) return;
		Trace.choice("punto", new double[] {stand.x, sector.minY(), stand.z},
			stands.stream().map(v -> new double[] {v.x, sector.minY(), v.z}).toList(), player.getX(), player.getY(), player.getZ());
	}

	/** Puntos del sector, con suelo, desde los que puede verse la casilla; los más cercanos primero. */
	private List<Vec3> stands(Game mc, Pos p) {
		double minX = sector.minX() + INSET;
		double maxX = sector.maxX() + 1 - INSET;
		double minZ = sector.minZ() + INSET;
		double maxZ = sector.maxZ() + 1 - INSET;
		double x = p.x() + 0.5;
		double z = p.z() + 0.5;
		List<Vec3> found = new ArrayList<>();
		for (double distance : new double[] {0.9, 1.4, 2.2, 3.2}) {
			for (double side : new double[] {0, 0.3, -0.3, 0.8, -0.8}) {
				// Desde cada lado que mire hacia el sector.
				if (p.x() < sector.minX()) found.add(new Vec3(sector.minX() + distance - 0.3, 0, z + side));
				else if (p.x() > sector.maxX()) found.add(new Vec3(sector.maxX() + 1.3 - distance, 0, z + side));
				else if (p.z() >= sector.minZ() && p.z() <= sector.maxZ()) {
					// En el suelo: alrededor.
					found.add(new Vec3(x + distance, 0, z + side));
					found.add(new Vec3(x - distance, 0, z + side));
				}
				if (p.z() < sector.minZ()) found.add(new Vec3(x + side, 0, sector.minZ() + distance - 0.3));
				else if (p.z() > sector.maxZ()) found.add(new Vec3(x + side, 0, sector.maxZ() + 1.3 - distance));
				else if (p.x() >= sector.minX() && p.x() <= sector.maxX()) {
					found.add(new Vec3(x + side, 0, z + distance));
					found.add(new Vec3(x + side, 0, z - distance));
				}
			}
		}
		Vec3 from = mc.player().position();
		return found.stream().map(v -> new Vec3(Math.clamp(v.x, minX, maxX), 0, Math.clamp(v.z, minZ, maxZ))).distinct()
			.filter(v -> {
				boolean floor = floored(mc, v.x, v.z);
				boolean pit = p.y() < sector.minY() && Math.hypot(v.x - x, v.z - z) < CLEAR_OF_PIT;
				if (Decisions.on() && (!floor || pit)) rejected.put(v, floor ? "sobre el hoyo" : "sin suelo");
				return floor && !pit;
			})
			.sorted(Comparator.comparingDouble(v -> Math.hypot(v.x - from.x, v.z - from.z))).toList();
	}

	/**
	 * En línea recta no se cruza ningún hueco del suelo ni hay un bloque en medio. Lo segundo pasa al volver de recoger
	 * fuera del sector: sin mirarlo se empujaba contra la roca hasta dar la casilla de la pared por inalcanzable.
	 */
	private boolean straight(Game mc, Vec3 to) {
		Vec3 from = mc.player().position();
		int steps = (int) Math.ceil(Math.hypot(to.x - from.x, to.z - from.z) / 0.25);
		for (int i = 1; i <= steps; i++) {
			double x = from.x + (to.x - from.x) * i / steps, z = from.z + (to.z - from.z) * i / steps;
			if (!floored(mc, x, z) || !mc.level().noBlockCollision(new AABB(x - 0.3, from.y + 0.01, z - 0.3, x + 0.3, from.y + 1.8, z + 0.3))) {
				return false;
			}
		}
		return true;
	}

	private boolean floored(Game mc, double x, double z) {
		BlockPos below = BlockPos.containing(x, sector.minY() - 1, z);
		return !mc.level().getBlockState(below).getCollisionShape(mc.level().blocks(), below).isEmpty();
	}

	private boolean overPit(Game.Body player, Pos p) {
		return p.y() < sector.minY() && Math.hypot(p.x() + 0.5 - player.getX(), p.z() + 0.5 - player.getZ()) < CLEAR_OF_PIT;
	}

	/**
	 * Va a por lo caído a mano en el sector y en la boca de los huecos, sin salir del sector. Lo que quede lejos, hondo,
	 * alto o en un hueco del suelo lo recoge el repaso. Devuelve false, con la recogida cerrada, si no hay nada.
	 */
	private boolean collect(Game mc) {
		Game.Body player = mc.player();
		AABB zone = new AABB(sector.minX() - 6, sector.minY() - 3, sector.minZ() - 6, sector.maxX() + 7, sector.maxY() + 1,
			sector.maxZ() + 7);
		Game.Drop near = mc.level().drops(zone).stream()
			.filter(item -> pickable(player, item))
			.min(Comparator.comparingDouble(player::distanceToSqr)).orElse(null);
		if (Decisions.on()) noteCollect(mc, zone, near);
		if (near == null || ++collecting > COLLECT_LIMIT) {
			walls.collected();
			collecting = 0;
			grabbing = 0;
			step = null;
			return false;
		}
		Trace.state(Trace.Do.PARED_RECOGE);
		Trace.item(near.getId());
		if (Trace.chooses("objeto", near.getId())) {
			Trace.choice("objeto", new double[] {near.getX(), near.getY(), near.getZ()},
				mc.level().drops(zone).stream()
					.filter(item -> !item.equals(near) && pickable(player, item))
					.map(item -> new double[] {item.getX(), item.getY(), item.getZ()}).toList(),
				player.getX(), player.getY(), player.getZ());
		}
		double x = Math.clamp(near.getX(), sector.minX() + INSET, sector.maxX() + 1 - INSET);
		double z = Math.clamp(near.getZ(), sector.minZ() + INSET, sector.maxZ() + 1 - INSET);
		// Sin pisar un hueco del suelo: desde el borde, o nada.
		if (Math.hypot(x - player.getX(), z - player.getZ()) > ARRIVED && straight(mc, new Vec3(x, 0, z))) {
			Walker.towards(mc, x, z);
			grabbing = 0;
			return true;
		}
		if (++grabbing > COLLECT_TICKS) {
			Decisions.gone("objeto:" + near.getId(), Decisions.End.ABANDONO, "no se dejó coger");
			skipped.add(near.getId());
			grabbing = 0;
		}
		return true;
	}

	private void noteCollect(Game mc, AABB zone, Game.Drop near) {
		Game.Body player = mc.player();
		List<Game.Drop> all = mc.level().drops(zone);
		if (all.isEmpty()) return;
		Decisions.Builder decision = Decisions.of("objeto", "mas-cercano@1").slot("pared")
			.from(player.getX(), player.getY(), player.getZ()).en("para", "pared").en("ticksRecogiendo", collecting);
		for (Game.Drop item : all) {
			Decisions.Candidate candidate = decision.candidate().id("id", item.getId())
				.with("p", new double[] {item.getX(), item.getY(), item.getZ()}).with("edad", item.tickCount())
				.score(player.distanceToSqr(item));
			if (item.equals(near)) decision.chose(candidate).ref("objeto:" + item.getId());
			else if (item.tickCount() < PICKABLE_AGE) candidate.discard("recién caído");
			else if (player.distanceTo(item) > COLLECT_REACH) candidate.discard("lejos");
			else if (skipped.contains(item.getId())) candidate.discard("no se dejó coger");
			else if (!pickable(player, item)) candidate.discard("fuera del sector o sin alcance");
		}
		if (near == null) decision.none("ninguno que cumpla");
		decision.commit();
	}

	private boolean pickable(Game.Body player, Game.Drop item) {
		return item.tickCount() >= PICKABLE_AGE && player.distanceTo(item) <= COLLECT_REACH && !skipped.contains(item.getId())
			&& (sector.contains(item.blockPosition()) || walls.opened(pos(item.blockPosition()))) && grabbable(item);
	}

	private boolean grabbable(Game.Drop item) {
		double x = Math.clamp(item.getX(), sector.minX() + INSET, sector.maxX() + 1 - INSET);
		double z = Math.clamp(item.getZ(), sector.minZ() + INSET, sector.maxZ() + 1 - INSET);
		return item.getY() > sector.minY() - 0.4 && item.getY() < sector.minY() + GRAB_HEIGHT
			&& Math.abs(item.getX() - x) < GRAB && Math.abs(item.getZ() - z) < GRAB;
	}

	/** Vuelve al pico; true si este tick se gastó en eso. */
	private boolean restore(Game.Body player) {
		if (tool < 0) return false;
		player.getInventory().setSelectedSlot(tool);
		tool = -1;
		return true;
	}

	/** Dónde hay piedra: casilla del inventario del jugador (la barra es 0..8), o −1. */
	static int stoneSlot(Game.Body player) {
		var items = player.getInventory().getNonEquipmentItems();
		for (int slot = 0; slot < items.size(); slot++) {
			if (items.get(slot).is(Items.COBBLESTONE) || items.get(slot).is(Items.STONE)) return slot;
		}
		return -1;
	}

	/** Casilla de la barra a la que traer la piedra: una vacía o la última sin herramienta, nunca la de la mano; −1 sin ninguna. */
	static int spare(Inventory inventory) {
		for (int slot = 0; slot < 9; slot++) {
			if (slot != inventory.getSelectedSlot() && inventory.getItem(slot).isEmpty()) return slot;
		}
		for (int slot = 8; slot >= 0; slot--) {
			if (slot != inventory.getSelectedSlot() && !inventory.getItem(slot).has(DataComponents.TOOL)) return slot;
		}
		return -1;
	}

	static Walls.Cell cell(Game mc, Pos p) {
		BlockPos pos = block(p);
		BlockState state = mc.level().getBlockState(pos);
		if (state.liquid()) return Walls.Cell.FLUID;
		String name = state.typeHolder().getRegisteredName();
		if (Ores.ore(name)) return Walls.Cell.ORE;
		if (Ores.loose(name)) return Walls.Cell.LOOSE;
		// Un bloque no entero que no se puede sustituir no se toca.
		return state.isAir() || state.canBeReplaced() ? Walls.Cell.HOLE : Walls.Cell.SOLID;
	}

	private static BlockPos block(Pos p) {
		return new BlockPos(p.x(), p.y(), p.z());
	}

	private static Pos pos(BlockPos p) {
		return new Pos(p.getX(), p.getY(), p.getZ());
	}
}
