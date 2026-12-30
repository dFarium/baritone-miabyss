package dev.benchclient;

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
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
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
	/** Lo que tarda en caer la grava, asomar un fluido y llegar un rechazo. La lava tarda 30 ticks en avanzar. */
	private static final int AFTER_BREAK_TICKS = 10;
	/** Ida y vuelta de sobra: el cliente predice el bloque puesto. */
	private static final int AFTER_PLACE_TICKS = 20;
	/** 1,5 s por objeto desde que se está al lado, o parado sin poder acercarse; lo que no se deje, lo recoge el repaso. */
	private static final int COLLECT_TICKS = 30;
	/** Tope de toda una recogida. */
	private static final int COLLECT_LIMIT = 600;
	/** Desde el borde del sector, lo más lejos que se recoge, y lo más alto sobre el suelo. */
	private static final double GRAB = 1.2;
	private static final double GRAB_HEIGHT = 2.2;
	/** Tope para llegar a un punto desde el que intentarlo. */
	private static final int WALK_TICKS = 100;
	private static final double ARRIVED = 0.2;
	/** El jugador no se acerca a menos de esto del borde del sector. */
	private static final double INSET = 0.35;
	/** Ni a menos de esto del centro de un hueco del suelo. */
	private static final double CLEAR_OF_PIT = 0.8;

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
	private int wait;
	private boolean striking;
	private int collecting;
	/** Objetos que no se dejaron coger, y ticks intentando el actual. */
	private final Set<Integer> skipped = new HashSet<>();
	private int grabbing;
	/** Casilla de la barra que tenía el pico, o −1 si no se ha cambiado. */
	private int tool = -1;
	private boolean needsStone;
	private boolean warned;

	WallRepair(Area sector, Walls walls, Miner miner, BooleanSupplier pace) {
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
	void release(Minecraft mc) {
		step = null;
		travel = null;
		stands.clear();
		stand = null;
		striking = false;
		collecting = 0;
		if (mc.player != null && tool >= 0) mc.player.getInventory().setSelectedSlot(tool);
		tool = -1;
	}

	/** Un tick; devuelve true cuando la pared del sector queda hecha. */
	boolean tick(Minecraft mc) {
		LocalPlayer player = mc.player;
		Trace.wall();
		Trace.state(Trace.Do.PARED_ESPERA);
		if (striking) {
			// El bloque a medias lo sigue la excavación; aquí ya terminó.
			striking = false;
			wait = AFTER_BREAK_TICKS;
		}
		if (wait > 0) {
			wait--;
			return false;
		}
		Trace.state(Trace.Do.PARED_BUSCA);
		if (step == null) {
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
		needsStone = step instanceof Walls.Step.NeedStone;
		switch (step) {
			case Walls.Step.Mine(Pos p) -> mine(mc, p);
			case Walls.Step.Fill(Pos p) -> fill(mc, p);
			case Walls.Step.Collect collect -> collect(mc);
			// Se vuelve a preguntar: la piedra puede llegar.
			case Walls.Step.NeedStone need -> {
				step = null;
				Trace.state(Trace.Do.ESPERA_OTRO);
				restore(player);
			}
			case Walls.Step.Done done -> {
				step = null;
				if (restore(player)) return false;
				Pos left = Walls.pending(p -> cell(mc, p), walls.surface());
				if (left != null) throw new IllegalStateException("No se pudo dejar bien la pared en " + left.x() + " " + left.y() + " " + left.z());
				return true;
			}
		}
		return false;
	}

	private void mine(Minecraft mc, Pos p) {
		LocalPlayer player = mc.player;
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
		walls.broke(p);
		miner.start(mc, hit);
		striking = true;
		step = null;
	}

	private void fill(Minecraft mc, Pos p) {
		LocalPlayer player = mc.player;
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
			else mc.gameMode.handleContainerInput(player.inventoryMenu.containerId, slot, free, ContainerInput.SWAP, player);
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
		Miner.look(player, hit.getLocation());
		mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
		player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
		walls.placed(p);
		wait = AFTER_PLACE_TICKS;
		step = null;
	}

	/** La cara de un bloque vecino que, al pulsarla, pone el nuevo en `pos`; null si no se ve ninguna. */
	static BlockHitResult against(Minecraft mc, Vec3 eye, BlockPos pos) {
		for (Direction side : Direction.values()) {
			BlockPos neighbor = pos.relative(side);
			BlockState state = mc.level.getBlockState(neighbor);
			// Sobre un cofre se abriría en vez de poner.
			if (state.hasBlockEntity() || state.getCollisionShape(mc.level, neighbor).isEmpty()) continue;
			BlockHitResult hit = Miner.aimFrom(mc.player, eye, neighbor, side.getOpposite());
			if (hit != null) return hit;
		}
		return null;
	}

	/** Ya se puede actuar desde aquí: se suelta a Baritone, si estaba llevando al jugador. */
	private boolean arrived(Minecraft mc) {
		if (travel == null) return true;
		if (!Travel.halt(mc)) return false;
		travel = null;
		return true;
	}

	/** Camina hacia el siguiente punto desde el que `sees` dice que se llega; sin ninguno, se da por imposible. */
	private void approach(Minecraft mc, Pos target, Predicate<Vec3> sees) {
		LocalPlayer player = mc.player;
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
			stands.addAll(stands(mc, target).stream().filter(v -> sees.test(new Vec3(v.x, sector.minY() + eye, v.z))).limit(4).toList());
		}
		if (stands.isEmpty()) {
			walls.unreachable(target);
			Trace.state(Trace.Do.PARED_BUSCA);
			BenchClient.LOGGER.info("Sin alcance desde el sector, se deja: {} en {} {} {}", cell(mc, target), target.x(), target.y(), target.z());
			walking = 0;
			step = null;
			return;
		}
		stand = stands.removeFirst();
		if (Trace.on()) notePoint(player);
		walking = 1;
		if (!straight(mc, stand)) travel = new Travel(stand.x, sector.minY(), stand.z);
	}

	/** Para la traza: el punto elegido y los que quedan por probar. */
	private void notePoint(LocalPlayer player) {
		if (!Trace.chooses("punto", stand)) return;
		Trace.choice("punto", new double[] {stand.x, sector.minY(), stand.z},
			stands.stream().map(v -> new double[] {v.x, sector.minY(), v.z}).toList(), player.getX(), player.getY(), player.getZ());
	}

	/** Puntos del sector, con suelo, desde los que puede verse la casilla; los más cercanos primero. */
	private List<Vec3> stands(Minecraft mc, Pos p) {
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
		Vec3 from = mc.player.position();
		return found.stream().map(v -> new Vec3(Math.clamp(v.x, minX, maxX), 0, Math.clamp(v.z, minZ, maxZ))).distinct()
			.filter(v -> floored(mc, v.x, v.z) && !(p.y() < sector.minY() && Math.hypot(v.x - x, v.z - z) < CLEAR_OF_PIT))
			.sorted(Comparator.comparingDouble(v -> Math.hypot(v.x - from.x, v.z - from.z))).toList();
	}

	/** En línea recta no se cruza ningún hueco del suelo. */
	private boolean straight(Minecraft mc, Vec3 to) {
		Vec3 from = mc.player.position();
		int steps = (int) Math.ceil(Math.hypot(to.x - from.x, to.z - from.z) / 0.25);
		for (int i = 1; i <= steps; i++) {
			if (!floored(mc, from.x + (to.x - from.x) * i / steps, from.z + (to.z - from.z) * i / steps)) return false;
		}
		return true;
	}

	private boolean floored(Minecraft mc, double x, double z) {
		BlockPos below = BlockPos.containing(x, sector.minY() - 1, z);
		return !mc.level.getBlockState(below).getCollisionShape(mc.level, below).isEmpty();
	}

	private boolean overPit(LocalPlayer player, Pos p) {
		return p.y() < sector.minY() && Math.hypot(p.x() + 0.5 - player.getX(), p.z() + 0.5 - player.getZ()) < CLEAR_OF_PIT;
	}

	/**
	 * Va a por lo caído en el sector y en la boca de los huecos, sin salir del sector. Lo que quede hondo, alto o en un
	 * hueco del suelo sale al taparlo, y lo recoge el repaso.
	 */
	private void collect(Minecraft mc) {
		LocalPlayer player = mc.player;
		Trace.state(Trace.Do.PARED_RECOGE);
		AABB zone = new AABB(sector.minX() - 6, sector.minY() - 3, sector.minZ() - 6, sector.maxX() + 7, sector.maxY() + 1,
			sector.maxZ() + 7);
		ItemEntity near = mc.level.getEntitiesOfClass(ItemEntity.class, zone).stream()
			.filter(item -> sector.contains(item.blockPosition()) || walls.opened(pos(item.blockPosition())))
			.filter(item -> !skipped.contains(item.getId()) && grabbable(item))
			.min(Comparator.comparingDouble(player::distanceToSqr)).orElse(null);
		if (near == null || ++collecting > COLLECT_LIMIT) {
			walls.collected();
			collecting = 0;
			grabbing = 0;
			skipped.clear();
			step = null;
			return;
		}
		Trace.item(near.getId());
		if (Trace.chooses("objeto", near.getId())) {
			Trace.choice("objeto", new double[] {near.getX(), near.getY(), near.getZ()},
				mc.level.getEntitiesOfClass(ItemEntity.class, zone).stream()
					.filter(item -> sector.contains(item.blockPosition()) || walls.opened(pos(item.blockPosition())))
					.filter(item -> item != near && !skipped.contains(item.getId()) && grabbable(item))
					.map(item -> new double[] {item.getX(), item.getY(), item.getZ()}).toList(),
				player.getX(), player.getY(), player.getZ());
		}
		double x = Math.clamp(near.getX(), sector.minX() + INSET, sector.maxX() + 1 - INSET);
		double z = Math.clamp(near.getZ(), sector.minZ() + INSET, sector.maxZ() + 1 - INSET);
		// Sin pisar un hueco del suelo: desde el borde, o nada.
		if (Math.hypot(x - player.getX(), z - player.getZ()) > ARRIVED && straight(mc, new Vec3(x, 0, z))) {
			Walker.towards(mc, x, z);
			grabbing = 0;
			return;
		}
		if (++grabbing > COLLECT_TICKS) {
			skipped.add(near.getId());
			grabbing = 0;
		}
	}

	private boolean grabbable(ItemEntity item) {
		double x = Math.clamp(item.getX(), sector.minX() + INSET, sector.maxX() + 1 - INSET);
		double z = Math.clamp(item.getZ(), sector.minZ() + INSET, sector.maxZ() + 1 - INSET);
		return item.getY() > sector.minY() - 0.4 && item.getY() < sector.minY() + GRAB_HEIGHT
			&& Math.abs(item.getX() - x) < GRAB && Math.abs(item.getZ() - z) < GRAB;
	}

	/** Vuelve al pico; true si este tick se gastó en eso. */
	private boolean restore(LocalPlayer player) {
		if (tool < 0) return false;
		player.getInventory().setSelectedSlot(tool);
		tool = -1;
		return true;
	}

	/** Dónde hay piedra: casilla del inventario del jugador (la barra es 0..8), o −1. */
	static int stoneSlot(LocalPlayer player) {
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

	static Walls.Cell cell(Minecraft mc, Pos p) {
		BlockPos pos = block(p);
		BlockState state = mc.level.getBlockState(pos);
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
