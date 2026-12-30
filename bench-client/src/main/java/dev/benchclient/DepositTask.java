package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.core.Decisions;
import com.google.gson.JsonObject;
import dev.benchclient.core.Burn;
import dev.benchclient.core.ChestChoice;
import dev.benchclient.core.Compact;
import dev.benchclient.core.Deposit;
import dev.benchclient.core.Packs;
import dev.benchclient.core.PickChoice;
import dev.benchclient.core.PickSwap;
import dev.benchclient.core.Restock;
import dev.benchclient.core.Supplies;
import dev.benchclient.core.Task;
import dev.benchclient.core.Toss;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Transfer;
import dev.benchclient.core.Worker;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Ir al depósito, traspasar y terminar, cofre a cofre; volver al trabajo lo hace la excavación. De cada cofre solo
 * sabe dónde está y dónde pararse: cómo se llega es cosa de `Travel`. En la estación de lava no traspasa: tira la
 * piedra que sobra. Si algún pico pide recambio, antes que nada lo cambia en los cofres `tools`; después, si hay mesa de
 * trabajo, compacta allí los minerales. En cualquier viaje pasa por los cofres `potions` y `food` si falta algo.
 * Con mochilas (docs/17), mientras todo quepa en ellas guarda sin viajar, y en el depósito las vacía por tandas.
 */
final class DepositTask implements Task, Transfer.Chest, Burn.Station {
	/** Con estas casillas libres o menos se va sin esperar al final del sector. */
	private final int FULL;
	/** Casillas de un cofre doble; las del jugador van detrás. */
	private static final int CHEST_SLOTS = 54;
	/** Con todos llenos se vuelve a probar cada 15 s. */
	private final int RETRY_TICKS;
	/** Cuánto puede moverse el jugador sin volver a calcular el tiro. */
	private final double DRIFT;
	/** Por debajo, el jugador está parado. */
	private final double STILL;
	/** A esta distancia de la estación se espera turno si otro la ocupa: dos en la misma casilla se empujan. */
	private final double QUEUE;
	private final double OCCUPIED;
	/** Tope de la espera: quien se quedó ahí sin trabajo no va a apartarse. Vaciar un inventario lleva unos 100 ticks. */
	private final int QUEUE_TICKS;
	/** El camino andando se comprueba como mucho una vez por segundo. */
	private final int CHECK_TICKS;
	/** Casillas que se dejan libres al sacar de las mochilas. */
	private final int SPARE;

	record Depot(BlockPos chest, double x, double y, double z, ChestChoice.Category category) {}

	/** Una mochila utilizable: su casilla del inventario, su nombre y lo que guarda cerrada. */
	private record Pack(int slot, String name, List<ItemStack> content) {}

	/** Un cofre de consumibles por el que pasar en este viaje. */
	private record Supply(Supplies.Kind kind, Depot chest, int target) {}

	private final Game mc;
	/** La excavación en curso, o null: acota el último paso del camino. */
	private LaneController lanes;
	private final List<Depot> depots;
	private final ChestChoice choice;
	/** El cofre al que va o en el que está. */
	private int target;
	/** Dice si se llega andando a un cofre, o null si no se comprueba. */
	private Predicate<Depot> onFoot;
	private boolean blocked;
	/** Viajes seguidos que no encontraron camino, y hasta cuándo no se vuelve a probar. */
	private int lost, lostUntil;
	private final int ROUTE_RETRY_TICKS, ROUTE_TRIES;
	private int ticks;
	private int checked;
	/** Todos llenos y sin haber entregado nada desde entonces. */
	private boolean stuck;
	/** Todos los cofres que tocan están llenos; dura hasta que se consiga entregar algo, reintentos incluidos. */
	private boolean full;
	/** Sin pico servible y sin recambio en los cofres `tools`; dura hasta que haya uno. */
	private boolean spareMissing;
	/** Ticks que faltan para volver a probar. */
	private int retry;
	/** Lo entregado en cada viaje, por nombre de objeto. */
	private Consumer<Map<String, Integer>> onDelivered = items -> {};
	private Map<String, Integer> before;
	/** Motivo del depósito pendiente, o null. */
	private String reason;
	private Travel travel;
	/** Ticks esperando turno en la estación en este trayecto. */
	private int queued;
	private Transfer transfer;
	/** En la estación de lava, en vez de `transfer`. */
	private Burn burn;
	/** La mesa de trabajo, o null: sin ella todo se guarda suelto. */
	private Depot table;
	/** En la mesa, en vez de `transfer`. */
	private Compact compact;
	/** El trayecto en curso va a la mesa. */
	private boolean toTable;
	/** Ya se pasó por la mesa en este viaje, bien o mal. */
	private boolean compactDone;
	/** Los cofres con picos de recambio, en orden. Vacía: un pico gastado solo lo cambia el usuario. */
	private List<Depot> tools = List.of();
	/** En un cofre `tools`, en vez de `transfer`. */
	private PickSwap swap;
	/** El trayecto en curso va a un cofre `tools`. */
	private boolean toTools;
	/** El cofre `tools` que toca. */
	private int tool;
	/** Ya se miraron los que hacía falta en este viaje. */
	private boolean toolsDone;
	/** Tipos sin recambio en el último viaje: no piden otro, se miran en el siguiente. */
	private final Set<PickSwap.Type> missing = EnumSet.noneOf(PickSwap.Type.class);
	private List<Depot> potions = List.of();
	private List<Depot> food = List.of();
	/** Lo que falta por visitar en este viaje: pociones y después comida. */
	private final ArrayDeque<Supply> supplies = new ArrayDeque<>();
	/** En un cofre `potions` o `food`, en vez de `transfer`. */
	private Restock restock;
	/** El trayecto en curso va a uno de ellos. */
	private boolean toSupply;
	/** Desde dónde y cómo se apuntó la última vez. */
	private Vec3 aimedFrom;
	private float aimedYaw;
	private float aimedPitch;
	/** El viaje pendiente ya se anotó en los ticks; guardar sin viajar no lo anota. */
	private boolean announced;
	/** Guardando en las mochilas (sin `announced`) o sacando de ellas (con él), en vez de `transfer`. */
	private Packs packs;
	/** Ya llegó al depósito en este viaje: las mochilas se pueden vaciar donde está. */
	private boolean atDepot;
	/** El trayecto en curso va al depósito solo para vaciar las mochilas. */
	private boolean toUnpack;
	/** Nombres de las mochilas que fallaron: no se usan hasta el próximo viaje. */
	private final Set<String> failedPacks = new HashSet<>();
	private boolean warnedPacks;
	/** Lo que tampoco había en el depósito en el último viaje: no provoca otro. */
	private final Set<Supplies.Kind> dry = EnumSet.noneOf(Supplies.Kind.class);
	/** Las que en este viaje no se pudieron mirar: no se sabe si el cofre tiene. */
	private final Set<Supplies.Kind> unseen = EnumSet.noneOf(Supplies.Kind.class);
	/** Cuándo mirar el cursor tras soltar a medias una mochila, o 0. */
	private int strayAt;
	/** Anotación para el tick en curso, o null. */
	private JsonObject note;

	DepositTask(Game mc, LaneController lanes, List<Depot> depots) {
		this(mc, lanes, depots, kind -> false);
	}

	DepositTask(Game mc, LaneController lanes, List<Depot> depots, Predicate<Deposit.Kind> quotaReached) {
		Params params = mc.params();
		FULL = params.integer("DepositTask.FULL");
		RETRY_TICKS = params.integer("DepositTask.RETRY_TICKS");
		ROUTE_RETRY_TICKS = params.integer("DepositTask.ROUTE_RETRY_TICKS");
		ROUTE_TRIES = params.integer("DepositTask.ROUTE_TRIES");
		DRIFT = params.real("DepositTask.DRIFT");
		STILL = params.real("DepositTask.STILL");
		QUEUE = params.real("DepositTask.QUEUE");
		OCCUPIED = params.real("DepositTask.OCCUPIED");
		QUEUE_TICKS = params.integer("DepositTask.QUEUE_TICKS");
		CHECK_TICKS = params.integer("DepositTask.CHECK_TICKS");
		SPARE = params.integer("DepositTask.SPARE");
		this.mc = mc;
		this.lanes = lanes;
		this.depots = List.copyOf(depots);
		choice = new ChestChoice(depots.stream().map(Depot::category).toList(), quotaReached);
	}

	/** La mesa de trabajo del depósito; no es un cofre y no entra en la elección. */
	void table(Depot crafting) {
		table = crafting;
	}

	/** Los cofres con picos de recambio; como la mesa, no entran en la elección. */
	void tools(List<Depot> chests) {
		tools = List.copyOf(chests);
	}

	/** Los cofres de consumibles; no entran en la elección ni provocan viajes. */
	void supplies(List<Depot> potionChests, List<Depot> foodChests) {
		potions = List.copyOf(potionChests);
		food = List.copyOf(foodChests);
	}

	boolean storageFull() {
		return full;
	}

	/** No hay de dónde sacar un pico de recambio. Solo tiene sentido sin ninguno servible. */
	boolean noSpare() {
		return tools.isEmpty() || spareMissing;
	}

	/** Casillas libres entre todas las mochilas utilizables, o null sin ninguna. */
	Integer packFree() {
		List<Pack> packs = usablePacks();
		return packs.isEmpty() ? null : packs.stream().mapToInt(pack -> 27 - pack.content.size()).sum();
	}

	/** Parado esperando a que alguien haga sitio o reponga. */
	boolean waiting() {
		return stuck;
	}

	void onFoot(Predicate<Depot> reachable) {
		onFoot = reachable;
	}

	void lanes(LaneController lanes) {
		this.lanes = lanes;
	}

	void onDelivered(Consumer<Map<String, Integer>> action) {
		onDelivered = action;
	}

	/** Pide un depósito; si ya hay uno pendiente, vale ese. */
	void request(String why) {
		if (reason != null) return;
		reason = why;
		checked = ticks - CHECK_TICKS;
	}

	/** Motivo del depósito pendiente, o null. */
	String pending() {
		return reason;
	}

	/** Lo que hay que anotar en el tick, una sola vez. */
	JsonObject takeNote() {
		JsonObject taken = note;
		note = null;
		return taken;
	}

	@Override
	public Priority priority() {
		return Priority.INVENTORY;
	}

	@Override
	public boolean wants() {
		// Sin camino y con sitio de sobra, queda pendiente y se sigue trabajando.
		return reason != null && (stuck || !blocked || free() <= FULL || packs != null || stowable());
	}

	@Override
	public boolean canYield() {
		return mc.player().onGround();
	}

	@Override
	public Worker.State state() {
		if (reason == null) return Worker.State.WAITING;
		if (stuck) return Worker.State.WAITING_FOR_OPERATOR;
		return transfer != null || burn != null || compact != null || swap != null || restock != null || packs != null ? Worker.State.DEPOSITING
			: Worker.State.NAVIGATING;
	}

	@Override
	public void observe() {
		ticks++;
		settle();
		if (spareMissing && !Miner.exhausted(mc.player())) spareMissing = false;
		if (travel != null || transfer != null || burn != null || compact != null || swap != null || restock != null || packs != null) return;
		boolean deliverable = !pendingKinds().isEmpty();
		if (reason == null && swapPending()) request("picos");
		else if (reason == null && deliverable && free() <= FULL) request("lleno");
		else if (reason != null && !deliverable && !swapPending() && supplies.isEmpty() && !mustUnload()) finish();
		if (ticks < lostUntil) return;
		if (lost > 0 && onFoot == null) blocked = false;
		if (reason != null && onFoot != null && ticks - checked >= CHECK_TICKS && mc.player().onGround()) {
			checked = ticks;
			blocked = !onFoot.test(swapPending() && (!toolsDone || depots.isEmpty()) ? tools.get(tool) : depots.get(choice.next(pendingKinds()).orElse(0)));
		}
	}

	@Override
	public void take() {
		Walker.stop(mc);
		travel = null;
		transfer = null;
		burn = null;
		compact = null;
		swap = null;
		restock = null;
		packs = null;
		atDepot = false;
		toUnpack = false;
	}

	/** Sin camino ahora, por ejemplo en un pozo que otro aún está abriendo: queda pendiente y se vuelve a probar. */
	private void noWay(IllegalStateException error) {
		if (++lost >= ROUTE_TRIES) throw error;
		if (lost == 1) BenchClient.LOGGER.warn("Sin camino al depósito, se reintenta: {}", error.getMessage());
		Walker.stop(mc);
		travel = null;
		blocked = true;
		lostUntil = ticks + ROUTE_RETRY_TICKS;
	}

	/** Empieza el viaje: es lo que se cuenta como tal. */
	private void announce() {
		announced = true;
		Trace.forget("cofre");
		failedPacks.clear();
		choice.startTrip();
		startTools();
		note = new JsonObject();
		note.addProperty("reason", reason);
		note.addProperty("free", free());
	}

	@Override
	public void tick() {
		Trace.state(atDepot ? Trace.Do.MUEVE_COFRES : Trace.Do.MUEVE_DEPOSITO);
		if (retry > 0) {
			// Sin sitio donde guardar, o sin pico de recambio.
			Trace.state(full ? Trace.Do.DEPO_COLA : Trace.Do.ESPERA_OTRO);
			Walker.stop(mc);
			if (--retry == 0) {
				choice.startOver();
				startTools();
			}
			return;
		}
		if (strayAt > 0) {
			Trace.state(Trace.Do.DEPO_MOCHILA);
			Walker.stop(mc);
			return;
		}
		if (!announced && packs == null) {
			if (!stowable()) {
				announce();
			} else {
				Walker.stop(mc);
				Trace.state(Trace.Do.DEPO_MOCHILA);
				if (mc.player().onGround()) packs = new Packs(packBox(false));
				return;
			}
		}
		if (packs != null) {
			packsTick();
			return;
		}
		if (swap != null) {
			swapTick();
			return;
		}
		if (restock != null) {
			restockTick();
			return;
		}
		if (burn != null) {
			burnTick();
			return;
		}
		if (compact != null) {
			compactTick();
			return;
		}
		if (transfer == null) {
			if (travel == null && !head()) {
				if (reason != null) Trace.state(packs != null ? Trace.Do.DEPO_MOCHILA : Trace.Do.DEPO_COLA);
				return;
			}
			Depot depot = toTools ? tools.get(tool) : toSupply ? supplies.getFirst().chest : toTable ? table : depots.get(target);
			if (queueing(depot)) return;
			try {
				// Fuera del área no se recorta el objetivo a la franja propia.
				if (!travel.tick(mc, lanes != null && lanes.inTeam(depot.x, depot.z) ? lanes : null)) return;
			} catch (IllegalStateException error) {
				if (!toTable && !toSupply) {
					noWay(error);
					return;
				}
				// Ni compactar ni reabastecer detienen el trabajo.
				travel = null;
				if (toSupply) giveUpSupply(error.getMessage());
				else giveUpTable(error.getMessage());
				return;
			}
			travel = null;
			lost = 0;
			atDepot = true;
			if (toUnpack) {
				toUnpack = false;
				return;
			}
			if (toTools) {
				swap = new PickSwap(toolChest(depot.chest));
			} else if (toSupply) {
				Supply supply = supplies.getFirst();
				restock = new Restock(supplyChest(depot.chest, supply.kind), supply.target);
			} else if (toTable) {
				compact = new Compact(crafting());
			} else if (depot.category == ChestChoice.Category.LAVA) {
				burn = new Burn(this);
			} else {
				transfer = new Transfer(this);
				before = counts();
			}
			return;
		}
		Trace.state(Trace.Do.DEPO_COFRE);
		Walker.stop(mc);
		try {
			if (!transfer.tick()) return;
		} catch (IllegalStateException error) {
			throw located(error);
		}
		note = new JsonObject();
		note.addProperty("stacks", transfer.delivered());
		if (!report().isEmpty()) {
			stuck = false;
			full = false;
		}
		choice.visited(target, transfer.full());
		transfer = null;
		finishIfDone();
	}

	private void finishIfDone() {
		if (pendingKinds().isEmpty() && !swapPending() && supplies.isEmpty() && !mustUnload()) finish();
	}

	/** Lleva mochilas utilizables y algo que entregar, suelto o en ellas. */
	boolean carrying() {
		return !depots.isEmpty() && !usablePacks().isEmpty() && (!pendingKinds().isEmpty() || loaded());
	}

	/** Alguna mochila de las que no fallaron tiene algo dentro. */
	private boolean loaded() {
		return usablePacks().stream().anyMatch(pack -> !pack.content.isEmpty());
	}

	/** El viaje no termina con las mochilas llenas. Sin anunciar, solo la espera sin sector lo provoca por ellas. */
	private boolean mustUnload() {
		return reason != null && (announced || reason.equals("espera")) && !depots.isEmpty() && loaded();
	}

	/** Al terminar un sector o llenarse, si todo lo entregable cabe en las mochilas no hace falta viajar. */
	private boolean stowable() {
		if (announced || reason == null || !reason.equals("sector") && !reason.equals("lleno")) return false;
		List<Pack> usable = usablePacks();
		if (usable.isEmpty() || depots.isEmpty() || swapPending() || runOut()) return false;
		List<ItemStack> kinds = new ArrayList<>();
		List<Deposit.Stack> carried = carried();
		List<Integer> slots = Deposit.toDeliver(carried);
		var items = mc.player().getInventory().getNonEquipmentItems();
		List<Packs.Load> loose = slots.stream().map(slot -> load(kinds, items.get(slot))).toList();
		return !loose.isEmpty()
			&& Packs.fitsAll(loose, usable.stream().map(pack -> pack.content.stream().map(item -> load(kinds, item)).toList()).toList());
	}

	/** Se quedó sin algo que sí había en el depósito la última vez: guardar sin viajar no lo repondría. */
	private boolean runOut() {
		return !potions.isEmpty() && lacks(Supplies.Kind.POTION) || !food.isEmpty() && lacks(Supplies.Kind.FOOD);
	}

	private boolean lacks(Supplies.Kind kind) {
		return !dry.contains(kind) && ConsumeTask.count(mc.player(), kind) == 0;
	}

	private static Packs.Load load(List<ItemStack> kinds, ItemStack item) {
		int key = 0;
		while (key < kinds.size() && !ItemStack.isSameItemSameComponents(kinds.get(key), item)) key++;
		if (key == kinds.size()) kinds.add(item);
		return new Packs.Load(key, item.getCount(), item.getMaxStackSize());
	}

	/** Cajas de shulker con un nombre que no se repite, sin las que fallaron. */
	private List<Pack> usablePacks() {
		var items = mc.player().getInventory().getNonEquipmentItems();
		Map<String, Integer> names = new LinkedHashMap<>();
		for (ItemStack item : items) if (shulker(item) && item.has(DataComponents.CUSTOM_NAME)) names.merge(name(item), 1, Integer::sum);
		List<Pack> found = new ArrayList<>();
		boolean unusable = false;
		for (int slot = 0; slot < items.size(); slot++) {
			ItemStack item = items.get(slot);
			if (!shulker(item)) continue;
			if (!item.has(DataComponents.CUSTOM_NAME) || names.get(name(item)) > 1) unusable = true;
			else if (!failedPacks.contains(name(item))) found.add(new Pack(slot, name(item), content(item)));
		}
		if (unusable && !warnedPacks) {
			warnedPacks = true;
			BenchClient.LOGGER.warn("Hay cajas de shulker sin nombre o con el nombre repetido: no se usan como mochilas");
		}
		return found;
	}

	private static boolean shulker(ItemStack item) {
		return item.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock;
	}

	private static String name(ItemStack item) {
		return item.get(DataComponents.CUSTOM_NAME).getString();
	}

	private static List<ItemStack> content(ItemStack pack) {
		return pack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyItemCopyStream().toList();
	}

	private void packsTick() {
		Trace.state(Trace.Do.DEPO_MOCHILA);
		Walker.stop(mc);
		if (!packs.tick()) return;
		boolean unload = announced;
		notePacks(unload);
		if (packs.moved() == 0) {
			// Sin avanzar nada se repetiría sin fin: se apartan las que se iban a usar.
			usablePacks().stream().filter(pack -> !unload || !pack.content.isEmpty())
				.forEach(pack -> failPack(pack.name, "no se movió nada"));
		}
		packs = null;
		if (!unload) {
			if (pendingKinds().isEmpty()) finish();
			return;
		}
		// Cada tanda puede volver a usar los cofres y la mesa.
		choice.startTrip();
		compactDone = false;
		finishIfDone();
	}

	private void notePacks(boolean unload) {
		if (packs.moved() == 0) return;
		if (note == null) note = new JsonObject();
		note.addProperty(unload ? "unpacked" : "packed", packs.moved());
		stuck = false;
	}

	private void failPack(String pack, String why) {
		failedPacks.add(pack);
		if (note == null) note = new JsonObject();
		note.addProperty("packFailed", pack + ": " + why);
		BenchClient.LOGGER.warn("La mochila {} no se usa hasta el próximo viaje: {}", pack, why);
	}

	/** Tras soltar a medias: la ventana puede llegar después, y el cursor solo se sabe cuando el servidor contesta. */
	private void settle() {
		if (strayAt == 0 || packs != null) return;
		if (mc.player().containerMenu() instanceof ShulkerBoxMenu) mc.player().closeContainer();
		if (ticks < strayAt) return;
		strayAt = 0;
		if (!shulker(mc.player().inventoryMenu().getCarried())) return;
		var items = mc.player().getInventory().getNonEquipmentItems();
		for (int slot = 0; slot < items.size(); slot++) {
			if (items.get(slot).isEmpty()) {
				pickup(slot, 0);
				return;
			}
		}
	}

	/** Un clic en una casilla del inventario sin otra ventana abierta; botón 0, izquierdo; 1, derecho. */
	private void pickup(int slot, int button) {
		mc.gameMode().handleContainerInput(mc.player().inventoryId(), menuSlot(slot), button, ContainerInput.PICKUP, mc.player());
	}

	private Packs.Box packBox(boolean unload) {
		return new Packs.Box() {
			@Override
			public int next(Set<Integer> done) {
				int found = pick(done);
				if (Decisions.on()) notePack(done, found, unload);
				return found;
			}

			private int pick(Set<Integer> done) {
				if (unload && free() <= SPARE) return -1;
				List<ItemStack> kinds = new ArrayList<>();
				List<Deposit.Stack> carried = carried();
				List<Integer> slots = Deposit.toDeliver(carried);
				var items = mc.player().getInventory().getNonEquipmentItems();
				List<Packs.Load> loose = unload ? List.of() : slots.stream().map(slot -> load(kinds, items.get(slot))).toList();
				for (Pack pack : usablePacks()) {
					if (done.contains(pack.slot)) continue;
					if (unload) {
						if (!pack.content.isEmpty()) return pack.slot;
						continue;
					}
					List<Packs.Load> held = pack.content.stream().map(item -> load(kinds, item)).toList();
					if (loose.stream().anyMatch(stack -> Packs.hasRoom(held, stack))) return pack.slot;
				}
				return -1;
			}

			@Override
			public boolean open(int pack) {
				close();
				if (!mc.player().inventoryMenu().getCarried().isEmpty() || !shulker(mc.player().getInventory().getNonEquipmentItems().get(pack))) return false;
				// El cliente supone que coge la caja; el servidor lo corrige y abre la ventana.
				pickup(pack, 1);
				return true;
			}

			@Override
			public boolean isOpen() {
				return mc.player().containerMenu() instanceof ShulkerBoxMenu && mc.player().containerMenu().getCarried().isEmpty();
			}

			@Override
			public boolean putBack(int pack) {
				if (mc.player().containerMenu() != mc.player().inventoryMenu() || mc.player().inventoryMenu().getCarried().isEmpty()) return false;
				pickup(pack, 0);
				return true;
			}

			@Override
			public List<Integer> source() {
				var menu = mc.player().containerMenu();
				if (unload) {
					List<Integer> filled = new ArrayList<>();
					for (int slot = 0; slot < Packs.SLOTS; slot++) if (!menu.getSlot(slot).getItem().isEmpty()) filled.add(slot);
					return filled;
				}
				List<Deposit.Stack> stacks = new ArrayList<>();
				for (int slot = Packs.SLOTS; slot < menu.slots.size(); slot++) add(stacks, slot, menu.getSlot(slot).getItem());
				List<Integer> slots = Deposit.toDeliver(stacks);
				// Lo valioso primero; la piedra, después.
				return stacks.stream().filter(stack -> slots.contains(stack.slot()))
					.sorted((a, b) -> Boolean.compare(a.kind().rock(), b.kind().rock())).map(Deposit.Stack::slot).toList();
			}

			@Override
			public List<Integer> movable(List<Integer> source) {
				if (unload) return source.subList(0, Math.clamp(free() - SPARE, 0, source.size()));
				List<ItemStack> kinds = new ArrayList<>();
				var menu = mc.player().containerMenu();
				List<Packs.Load> held = new ArrayList<>();
				for (int slot = 0; slot < Packs.SLOTS; slot++) {
					ItemStack item = menu.getSlot(slot).getItem();
					if (!item.isEmpty()) held.add(load(kinds, item));
				}
				return source.stream().filter(slot -> Packs.hasRoom(held, load(kinds, menu.getSlot(slot).getItem()))).toList();
			}

			@Override
			public void click(int slot) {
				DepositTask.this.click(slot);
			}

			@Override
			public void close() {
				DepositTask.this.close();
			}

			@Override
			public void failed(int pack, String why) {
				ItemStack item = mc.player().getInventory().getNonEquipmentItems().get(pack);
				if (shulker(item) && item.has(DataComponents.CUSTOM_NAME)) failPack(name(item), why);
			}
		};
	}

	private void startTools() {
		tool = 0;
		toolsDone = false;
		missing.clear();
		supplies.clear();
		unseen.clear();
		// La comida primero: es una casilla, y sin ella se pasa hambre.
		plan(Supplies.Kind.FOOD, food);
		plan(Supplies.Kind.POTION, potions);
	}

	private void plan(Supplies.Kind kind, List<Depot> chests) {
		if (chests.isEmpty()) return;
		int target = Supplies.target(kind, ConsumeTask.count(mc.player(), kind), !usablePacks().isEmpty());
		if (Decisions.on()) {
			Decisions.Builder decision = Decisions.of("reponer", "hasta-el-objetivo@1").slot("cuanto-" + kind).en("que", kind)
				.en("llevadas", ConsumeTask.count(mc.player(), kind)).en("objetivo", target).en("conMochilas", !usablePacks().isEmpty());
			for (int i = 0; i < chests.size(); i++) {
				Depot chest = chests.get(i);
				Decisions.Candidate candidate = decision.candidate().id("p", new double[] {chest.x, chest.y, chest.z}).score(i);
				if (target <= 0) candidate.discard("hay de sobra");
				else if (i == 0) decision.chose(candidate);
			}
			if (target <= 0) decision.none("hay de sobra");
			decision.commit();
		}
		if (target > 0) chests.forEach(chest -> supplies.add(new Supply(kind, chest, target)));
	}

	private void restockTick() {
		Trace.state(supplies.getFirst().kind == Supplies.Kind.FOOD ? Trace.Do.DEPO_COMIDA : Trace.Do.DEPO_POCIONES);
		Walker.stop(mc);
		if (!restock.tick()) return;
		Supply supply = supplies.removeFirst();
		note = new JsonObject();
		note.addProperty(supply.kind == Supplies.Kind.POTION ? "potions" : "food", restock.taken());
		if (restock.failure() != null) {
			unseen.add(supply.kind);
			note.addProperty("restockFailed", restock.failure());
			BenchClient.LOGGER.warn("No se pudo reabastecer: {} ({})", restock.failure(), supply.chest.chest.toShortString());
		}
		if (restock.taken() > 0) stuck = false;
		restock = null;
		finishIfDone();
	}

	/** Se anota y se pasa al siguiente. */
	private void giveUpSupply(String why) {
		Supply supply = supplies.removeFirst();
		unseen.add(supply.kind);
		note = new JsonObject();
		note.addProperty("restockFailed", why);
		BenchClient.LOGGER.warn("No se pudo reabastecer: {} ({})", why, supply.chest.chest.toShortString());
	}

	private Restock.Box supplyChest(BlockPos pos, Supplies.Kind kind) {
		Predicate<ItemStack> wanted = ConsumeTask.matches(kind);
		return new Restock.Box() {
			@Override
			public boolean open() {
				return use(pos);
			}

			@Override
			public boolean isOpen() {
				return mc.player().containerMenu() instanceof ChestMenu;
			}

			@Override
			public int held() {
				return ConsumeTask.count(mc.player(), kind);
			}

			@Override
			public int find() {
				ChestMenu menu = (ChestMenu) mc.player().containerMenu();
				for (int slot = 0; slot < menu.getRowCount() * 9; slot++) {
					ItemStack item = menu.getSlot(slot).getItem();
					if (!wanted.test(item)) continue;
					if (room(item)) {
						if (Decisions.on()) noteSlots(slot);
						return slot;
					}
					// Queda, pero no cabe: el cofre no está vacío.
					unseen.add(kind);
				}
				if (Decisions.on()) noteSlots(-1);
				return -1;
			}

			/** Para la grabación: lo que hay en el cofre que sirva, en orden de casilla. */
			private void noteSlots(int found) {
				ChestMenu menu = (ChestMenu) mc.player().containerMenu();
				Decisions.Builder decision = Decisions.of("reponer", "primero-que-quepa@1").slot("casilla").en("que", kind);
				for (int slot = 0; slot < menu.getRowCount() * 9; slot++) {
					ItemStack item = menu.getSlot(slot).getItem();
					if (!wanted.test(item)) continue;
					Decisions.Candidate candidate = decision.candidate().id("casilla", slot)
						.id("objeto", item.typeHolder().getRegisteredName()).with("n", item.getCount()).score(slot);
					if (slot == found) decision.chose(candidate);
					else if (!room(item)) candidate.discard("no cabe");
				}
				if (found < 0) decision.none("nada que sirva y quepa");
				decision.commit();
			}

			@Override
			public void take(int slot) {
				DepositTask.this.click(slot);
			}

			@Override
			public void close() {
				DepositTask.this.close();
			}
		};
	}

	/** Cabe en el inventario, aunque sea en parte. */
	private boolean room(ItemStack item) {
		return mc.player().getInventory().getNonEquipmentItems().stream()
			.anyMatch(held -> held.isEmpty() || ItemStack.isSameItemSameComponents(held, item) && held.getCount() < held.getMaxStackSize());
	}

	/**
	 * Algún pico de la barra pide recambio y hay dónde buscarlo. Con uno servible todavía, lo que no se encontró espera
	 * al siguiente viaje; sin ninguno, se insiste.
	 */
	private boolean swapPending() {
		if (tools.isEmpty()) return false;
		Set<PickSwap.Type> wanted = wantedPicks();
		if (wanted.isEmpty()) return false;
		return Miner.exhausted(mc.player()) || !toolsDone && !missing.containsAll(wanted);
	}

	/** En un viaje ya empezado se cambian también los que no llegarían al final del próximo sector. */
	private Set<PickSwap.Type> wantedPicks() {
		return PickSwap.types(Miner.picks(mc.player().getInventory()), announced ? PickSwap.ROUTINE : PickSwap.REPLACE);
	}

	private void swapTick() {
		Trace.state(Trace.Do.DEPO_PICOS);
		Walker.stop(mc);
		if (!swap.tick()) return;
		note = new JsonObject();
		note.addProperty("picks", swap.swapped());
		if (swap.swapped() > 0) stuck = false;
		if (swap.failure() != null) {
			note.addProperty("swapFailed", swap.failure());
			BenchClient.LOGGER.warn("No se pudo cambiar el pico: {} ({})", swap.failure(), tools.get(tool).chest.toShortString());
		}
		swap = null;
		Set<PickSwap.Type> wanted = wantedPicks();
		if (wanted.isEmpty() || ++tool >= tools.size()) {
			toolsDone = true;
			tool = 0;
			missing.addAll(wanted);
			if (!wanted.isEmpty()) {
				note.addProperty("noSpare", wanted.toString());
				BenchClient.LOGGER.warn("Sin pico de recambio en los cofres tools: {}", wanted);
				if (Miner.exhausted(mc.player())) spareMissing = true;
			}
		}
		finishIfDone();
	}

	private PickSwap.Box toolChest(BlockPos pos) {
		return new PickSwap.Box() {
			@Override
			public boolean open() {
				return use(pos);
			}

			@Override
			public boolean isOpen() {
				// Un cofre de picos puede ser sencillo.
				return mc.player().containerMenu() instanceof ChestMenu;
			}

			@Override
			public List<PickChoice.Pick> chest() {
				List<PickChoice.Pick> picks = new ArrayList<>();
				ChestMenu menu = (ChestMenu) mc.player().containerMenu();
				for (int slot = 0; slot < menu.getRowCount() * 9; slot++) Miner.add(picks, slot, menu.getSlot(slot).getItem());
				return picks;
			}

			@Override
			public List<PickChoice.Pick> hotbar() {
				return Miner.picks(mc.player().getInventory());
			}

			@Override
			public void swap(int chestSlot, int hotbarSlot) {
				mc.gameMode().handleContainerInput(mc.player().containerMenu().containerId, chestSlot, hotbarSlot, ContainerInput.SWAP, mc.player());
			}

			@Override
			public void close() {
				DepositTask.this.close();
			}
		};
	}

	private void compactTick() {
		Trace.state(Trace.Do.DEPO_MESA);
		Walker.stop(mc);
		if (!compact.tick()) return;
		note = new JsonObject();
		note.addProperty("compacted", compact.compacted());
		if (!compact.unknown().isEmpty()) {
			note.addProperty("unknownRecipes", compact.unknown().toString());
			BenchClient.LOGGER.warn("Sin receta en el libro, se guarda suelto: {}", compact.unknown());
		}
		if (compact.failure() != null) giveUpTable(compact.failure());
		if (compact.compacted() > 0) stuck = false;
		compactDone = true;
		compact = null;
	}

	/** Se anota y no se reintenta en este viaje: se guarda suelto. */
	private void giveUpTable(String why) {
		if (note == null) note = new JsonObject();
		note.addProperty("compactFailed", why);
		BenchClient.LOGGER.warn("No se pudo compactar, se guarda suelto: {} ({})", why, table.chest.toShortString());
		compactDone = true;
	}

	private Compact.Table crafting() {
		return new Compact.Table() {
			@Override
			public boolean open() {
				return use(table.chest);
			}

			@Override
			public boolean isOpen() {
				return mc.player().containerMenu() instanceof CraftingMenu;
			}

			@Override
			public int count(String material) {
				return plain().getOrDefault(material, 0);
			}

			@Override
			public boolean place(String material) {
				return mc.placeRecipe(Compact.BLOCKS.get(material), Compact.PER_BLOCK);
			}

			@Override
			public boolean result(String block) {
				ItemStack item = mc.player().containerMenu().getSlot(CraftingMenu.RESULT_SLOT).getItem();
				return !item.isEmpty() && item.typeHolder().getRegisteredName().equals(block);
			}

			@Override
			public void take() {
				DepositTask.this.click(CraftingMenu.RESULT_SLOT);
			}

			@Override
			public void close() {
				DepositTask.this.close();
			}
		};
	}

	/** Unidades sueltas por nombre, sin montones con nombre u otros datos: esos la receta no los toma. */
	private Map<String, Integer> plain() {
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (ItemStack item : mc.player().getInventory().getNonEquipmentItems()) {
			if (!item.isEmpty() && item.getComponentsPatch().isEmpty()) counts.merge(item.typeHolder().getRegisteredName(), item.getCount(), Integer::sum);
		}
		return counts;
	}

	/** Espera a unos pasos mientras otro tira; al quedar libre sigue el camino. */
	private boolean queueing(Depot depot) {
		// La mesa la pueden abrir varios a la vez: solo se espera para no empujarse en la casilla.
		if (!toTools && !toSupply && depot != table && depot.category != ChestChoice.Category.LAVA || queued >= QUEUE_TICKS) return false;
		if (Math.abs(mc.player().getY() - depot.y) >= Travel.LEVEL || !mc.player().onGround()) return false;
		double own = Math.hypot(mc.player().getX() - depot.x, mc.player().getZ() - depot.z);
		// Ya dentro de la casilla no se aparta: se resuelve apuntando otra vez.
		if (own < OCCUPIED || own > QUEUE) return false;
		boolean taken = mc.level().players().stream().anyMatch(other -> !other.isSpectator()
			&& Math.abs(other.position().y - depot.y) < 1 && Math.hypot(other.position().x - depot.x, other.position().z - depot.z) < OCCUPIED);
		if (!taken) return false;
		queued++;
		Trace.state(Trace.Do.DEPO_COLA);
		Walker.stop(mc);
		Travel.halt(mc);
		travel = new Travel(depot.x, depot.y, depot.z);
		return true;
	}

	/** Lo tirado no es un depósito: no pasa por `onDelivered`. */
	private void burnTick() {
		Trace.state(Trace.Do.DEPO_LAVA);
		Walker.stop(mc);
		try {
			if (!burn.tick()) return;
		} catch (IllegalStateException error) {
			throw located(error);
		}
		note = new JsonObject();
		note.addProperty("burned", burn.burned());
		if (burn.burned() > 0) {
			stuck = false;
			full = false;
		}
		// Sin poder usarla cuenta como llena: se sigue con lo que quede.
		choice.visited(target, burn.unavailable());
		burn = null;
		finishIfDone();
	}

	private IllegalStateException located(IllegalStateException error) {
		return new IllegalStateException(error.getMessage() + " | depósito en " + depots.get(target).chest.toShortString() + ", jugador en "
			+ mc.player().position() + ", inventario " + inventoryText(), error);
	}

	/** Sale hacia el siguiente cofre de comida o pociones. Devuelve false sin ninguno pendiente o si aún no puede. */
	private boolean headToSupply() {
		while (!supplies.isEmpty()) {
			Supply supply = supplies.getFirst();
			if (ConsumeTask.count(mc.player(), supply.kind) >= supply.target) {
				supplies.removeFirst();
				continue;
			}
			if (blocked) return false;
			if (onFoot != null && !onFoot.test(supply.chest)) {
				giveUpSupply("sin camino al cofre");
				continue;
			}
			toSupply = true;
			note(supply.chest, supply.kind == Supplies.Kind.FOOD ? food : potions);
			travel = new Travel(supply.chest.x, supply.chest.y, supply.chest.z);
			queued = 0;
			return true;
		}
		return false;
	}

	/** Sale hacia el cofre que toca. Devuelve false si no hay a dónde ir todavía. */
	private boolean head() {
		Walker.stop(mc);
		Set<Deposit.Kind> pending = pendingKinds();
		if (Decisions.on()) noteContent();
		toTable = false;
		toTools = false;
		toSupply = false;
		toUnpack = false;
		// Los picos, antes que la mesa y los cofres.
		if (!toolsDone && swapPending()) {
			if (blocked) return false;
			toTools = true;
			Depot chest = tools.get(tool);
			note(chest, tools);
			travel = new Travel(chest.x, chest.y, chest.z);
			queued = 0;
			return true;
		}
		// La comida y las pociones, con el inventario ya descargado: antes podían no caber.
		if (pending.isEmpty() && headToSupply()) return true;
		if (pending.isEmpty()) {
			if (!supplies.isEmpty()) return false;
			if (swapPending()) {
				// Ni un pico servible ni recambio: se espera junto al cofre.
				stuck = true;
				retry = RETRY_TICKS;
			} else if (!mustUnload()) {
				finish();
			} else if (atDepot) {
				if (mc.player().onGround()) packs = new Packs(packBox(true));
			} else if (!blocked) {
				// Hasta el depósito sin abrir ningún cofre.
				toUnpack = true;
				target = choice.next(EnumSet.allOf(Deposit.Kind.class)).orElse(0);
				Depot depot = depots.get(target);
				if (Trace.on()) note(depot, choice.candidates(EnumSet.allOf(Deposit.Kind.class)).stream().map(depots::get).toList());
				travel = new Travel(depot.x, depot.y, depot.z);
				queued = 0;
				return true;
			}
			return false;
		}
		if (Decisions.on() && table != null) noteCompact();
		if (table != null && !compactDone && !Compact.ready(plain()).isEmpty() && !blocked) {
			if (onFoot == null || onFoot.test(table)) {
				toTable = true;
				note(table, List.of(table));
				travel = new Travel(table.x, table.y, table.z);
				queued = 0;
				return true;
			}
			giveUpTable("sin camino a la mesa");
		}
		OptionalInt next = choice.next(pending);
		if (next.isEmpty()) {
			// Sin poder descargar, se intenta reponer con el sitio que haya.
			if (headToSupply()) return true;
			// Todos llenos: no se tira nada; se espera junto al último a que alguien haga sitio.
			stuck = true;
			full = true;
			retry = RETRY_TICKS;
			return false;
		}
		if (blocked) return false;
		target = next.getAsInt();
		Depot depot = depots.get(target);
		if (Trace.on()) note(depot, choice.candidates(pending).stream().map(depots::get).toList());
		travel = new Travel(depot.x, depot.y, depot.z);
		queued = 0;
		return true;
	}

	/** Para la traza: el sitio elegido entre los que sirven para lo que toca. */
	/** Para la grabación: a qué sitio se va y para qué. */
	private void noteSite(Depot to, List<Depot> candidates) {
		Decisions.Builder decision = Decisions.of("deposito", "sitio-del-viaje@1")
			.from(mc.player().getX(), mc.player().getY(), mc.player().getZ()).en("aPorPicos", toTools).en("aPorSuministro", toSupply)
			.en("aLaMesa", toTable).en("aVaciarMochilas", toUnpack);
		for (int i = 0; i < candidates.size(); i++) {
			Depot depot = candidates.get(i);
			Decisions.Candidate candidate = decision.candidate().id("p", new double[] {depot.x, depot.y, depot.z})
				.id("categoria", depot.category).score(i);
			if (depot.equals(to)) decision.chose(candidate);
			else candidate.discard("otro destino");
		}
		decision.commit();
	}

	/** Qué se entrega y qué se queda de lo que se lleva. */
	private void noteContent() {
		List<Deposit.Stack> carried = carried();
		if (carried.isEmpty()) return;
		List<Integer> deliver = Deposit.toDeliver(carried);
		var items = mc.player().getInventory().getNonEquipmentItems();
		Decisions.Builder decision = Decisions.of("deposito", "reserva-lo-justo@1").slot("contenido");
		boolean first = true;
		for (Deposit.Stack stack : carried) {
			ItemStack item = items.get(stack.slot());
			Decisions.Candidate candidate = decision.candidate().id("casilla", stack.slot())
				.id("objeto", item.typeHolder().getRegisteredName()).id("clase", stack.kind()).with("n", item.getCount()).score(stack.slot());
			if (!deliver.contains(stack.slot())) candidate.discard("se queda");
			else if (first) {
				decision.chose(candidate);
				first = false;
			}
		}
		if (first) decision.none("nada que entregar");
		decision.commit();
	}

	private void noteCompact() {
		Map<String, Integer> counts = plain();
		List<String> ready = Compact.ready(counts);
		Decisions.Builder decision = Decisions.of("compactar", "nueve-o-mas@1").en("yaCompactado", compactDone).en("bloqueado", blocked);
		int order = 0;
		for (String material : Compact.BLOCKS.keySet()) {
			int count = counts.getOrDefault(material, 0);
			if (count == 0) continue;
			Decisions.Candidate candidate = decision.candidate().id("objeto", material).with("n", count).score(order++);
			if (!ready.contains(material)) candidate.discard("menos de nueve");
			else if (material.equals(ready.getFirst())) decision.chose(candidate);
		}
		if (order == 0) return;
		if (ready.isEmpty()) decision.none("nada llega a nueve");
		decision.commit();
	}

	private void notePack(Set<Integer> done, int found, boolean unload) {
		Decisions.Builder decision = Decisions.of("mochila", "primera-que-sirva@1").en("sacando", unload).en("libres", free());
		int order = 0;
		for (Pack pack : usablePacks()) {
			Decisions.Candidate candidate = decision.candidate().id("casilla", pack.slot).with("montones", pack.content.size()).score(order++);
			if (pack.slot == found) decision.chose(candidate);
			else if (done.contains(pack.slot)) candidate.discard("ya usada");
			else if (unload && pack.content.isEmpty()) candidate.discard("vacía");
			// Las de antes de la elegida no sirvieron; las de después ni se miraron, y puntúan más.
			else if (found < 0 || pack.slot < found) candidate.discard(unload ? "sin sitio en el inventario" : "sin hueco");
		}
		if (found < 0) decision.none("ninguna sirve");
		decision.commit();
	}

	private void note(Depot to, List<Depot> candidates) {
		if (Decisions.on()) noteSite(to, candidates);
		if (!Trace.chooses("cofre", to.chest)) return;
		Trace.choice("cofre", new double[] {to.x, to.y, to.z},
			candidates.stream().filter(depot -> !depot.equals(to)).map(depot -> new double[] {depot.x, depot.y, depot.z}).toList(),
			mc.player().getX(), mc.player().getY(), mc.player().getZ());
	}

	private void finish() {
		if (announced) {
			dry.clear();
			for (Supplies.Kind kind : Supplies.Kind.values()) {
				if (ConsumeTask.count(mc.player(), kind) == 0 && !unseen.contains(kind)) dry.add(kind);
			}
		}
		reason = null;
		toolsDone = false;
		tool = 0;
		announced = false;
		compactDone = false;
		stuck = false;
		full = false;
		retry = 0;
		blocked = false;
		atDepot = false;
		toUnpack = false;
		supplies.clear();
	}

	private Set<Deposit.Kind> pendingKinds() {
		// Con solo cofres `tools` no hay dónde guardar.
		if (depots.isEmpty()) return EnumSet.noneOf(Deposit.Kind.class);
		List<Deposit.Stack> carried = carried();
		List<Integer> slots = Deposit.toDeliver(carried);
		Set<Deposit.Kind> kinds = EnumSet.noneOf(Deposit.Kind.class);
		for (Deposit.Stack stack : carried) if (slots.contains(stack.slot())) kinds.add(stack.kind());
		return kinds;
	}

	/** Uno por cofre: lo que salió del inventario aquí. */
	private Map<String, Integer> report() {
		Map<String, Integer> delivered = new LinkedHashMap<>(before);
		counts().forEach((item, count) -> delivered.merge(item, -count, Integer::sum));
		delivered.values().removeIf(count -> count <= 0);
		onDelivered.accept(delivered);
		return delivered;
	}

	@Override
	public void release() {
		Walker.stop(mc);
		// Lo que ya pasó al cofre se anota aunque el traspaso quede a medias.
		if (transfer != null) report();
		if (packs != null) {
			notePacks(announced);
			strayAt = ticks + 20;
			close();
			packs = null;
		}
		// Al cerrar, lo que haya en la cuadrícula vuelve al inventario.
		if (transfer != null || compact != null || swap != null || restock != null) close();
		travel = null;
		transfer = null;
		burn = null;
		compact = null;
		swap = null;
		restock = null;
	}

	@Override
	public boolean released() {
		return Travel.halt(mc);
	}

	@Override
	public void open() {
		if (!use(depots.get(target).chest)) throw new IllegalStateException("El cofre no está a la vista o al alcance");
	}

	/** Clic derecho en el bloque; devuelve false si no está a la vista o al alcance. */
	private boolean use(BlockPos pos) {
		BlockHitResult hit = Miner.aim(mc.player(), pos);
		if (hit == null) return false;
		Trace.block(pos.getX(), pos.getY(), pos.getZ());
		Miner.look(mc.player(), hit.getLocation());
		mc.gameMode().useItemOn(mc.player(), InteractionHand.MAIN_HAND, hit);
		mc.player().swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
		return true;
	}

	@Override
	public boolean isOpen() {
		return mc.player().containerMenu() instanceof ChestMenu menu && menu.getRowCount() * 9 == CHEST_SLOTS;
	}

	@Override
	public List<Deposit.Stack> inventory() {
		List<Deposit.Stack> stacks = new ArrayList<>();
		for (int slot = CHEST_SLOTS; slot < mc.player().containerMenu().slots.size(); slot++) {
			add(stacks, slot, mc.player().containerMenu().getSlot(slot).getItem());
		}
		// Solo lo que va en este cofre.
		stacks.removeIf(stack -> stack.kind() != Deposit.Kind.KEEP && !choice.accepts(target, stack.kind()));
		return stacks;
	}

	@Override
	public boolean fits(int slot) {
		ItemStack item = mc.player().containerMenu().getSlot(slot).getItem();
		for (int i = 0; i < CHEST_SLOTS; i++) {
			ItemStack held = mc.player().containerMenu().getSlot(i).getItem();
			if (held.isEmpty() || ItemStack.isSameItemSameComponents(held, item) && held.getCount() < held.getMaxStackSize()) return true;
		}
		return false;
	}

	@Override
	public void click(int slot) {
		mc.gameMode().handleContainerInput(mc.player().containerMenu().containerId, slot, 0, ContainerInput.QUICK_MOVE, mc.player());
	}

	@Override
	public void close() {
		if (mc.player().containerMenu() != mc.player().inventoryMenu()) mc.player().closeContainer();
	}

	@Override
	public boolean still() {
		return mc.player().onGround() && mc.player().getDeltaMovement().horizontalDistance() < STILL;
	}

	@Override
	public boolean aim() {
		close();
		BlockPos cell = depots.get(target).chest;
		if (!lavaSource(cell)) return false;
		Vec3 eye = mc.player().getEyePosition();
		OptionalDouble pitch = Toss.pitch(new Toss.World() {
			@Override
			public boolean collides(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
				return !mc.level().noBlockCollision(new AABB(minX, minY, minZ, maxX, maxY, maxZ));
			}

			@Override
			public boolean lava(int x, int y, int z) {
				return mc.level().getFluidState(new BlockPos(x, y, z)).is(FluidTags.LAVA);
			}

			@Override
			public double friction(int x, int y, int z) {
				return mc.level().getBlockState(new BlockPos(x, y, z)).getBlock().getFriction();
			}
		}, eye.x, eye.y, eye.z, cell.getX(), cell.getY(), cell.getZ());
		if (pitch.isEmpty()) return false;
		aimedFrom = mc.player().position();
		aimedYaw = Toss.yaw(eye.x, eye.z, cell.getX(), cell.getZ());
		aimedPitch = (float) pitch.getAsDouble();
		mc.player().setYRot(aimedYaw);
		mc.player().setXRot(aimedPitch);
		return true;
	}

	@Override
	public boolean steady() {
		// Con alguien empujando, el servidor puede verlo en otro sitio: no se tira hasta que pare.
		return still() && mc.player().position().distanceTo(aimedFrom) <= DRIFT && mc.player().getYRot() == aimedYaw && mc.player().getXRot() == aimedPitch
			&& lavaSource(depots.get(target).chest);
	}

	private boolean lavaSource(BlockPos cell) {
		FluidState fluid = mc.level().getFluidState(cell);
		return fluid.is(FluidTags.LAVA) && fluid.isSource();
	}

	@Override
	public List<Integer> surplus() {
		List<Deposit.Stack> carried = carried();
		List<Integer> slots = Deposit.toDeliver(carried);
		List<Integer> burn = carried.stream().filter(s -> slots.contains(s.slot()) && choice.burns(s.kind())).map(Deposit.Stack::slot).toList();
		if (Decisions.on()) {
			Decisions.Builder decision = Decisions.of("quemar", "piedra-que-sobra@1");
			for (Deposit.Stack stack : carried) {
				Decisions.Candidate candidate = decision.candidate().id("casilla", stack.slot()).id("clase", stack.kind()).score(stack.slot());
				if (!burn.contains(stack.slot())) candidate.discard("se guarda");
				else if (stack.slot() == burn.getFirst()) decision.chose(candidate);
			}
			if (burn.isEmpty()) decision.none("nada que tirar");
			decision.commit();
		}
		return burn;
	}

	@Override
	public boolean stone(int slot) {
		return choice.burns(kindOf(mc.player().inventoryMenu().getSlot(menuSlot(slot)).getItem()));
	}

	@Override
	public int stoneCount() {
		return mc.player().getInventory().getNonEquipmentItems().stream().filter(item -> kindOf(item).rock()).mapToInt(ItemStack::getCount).sum();
	}

	@Override
	public void toss(int slot) {
		// Botón 1: el montón entero. Sin mover el brazo.
		mc.gameMode().handleContainerInput(mc.player().inventoryId(), menuSlot(slot), 1, ContainerInput.THROW, mc.player());
	}

	/** En `inventoryMenu` la barra rápida (0 a 8 del inventario) va al final, desde la 36. */
	private static int menuSlot(int slot) {
		return slot < 9 ? 36 + slot : slot;
	}

	/** El tipo de un montón por su nombre; herramientas y consumibles los aparta `add`. */
	private static Deposit.Kind kindOf(ItemStack item) {
		if (item.isEmpty()) return Deposit.Kind.OTHER;
		return switch (item.typeHolder().getRegisteredName()) {
			case "minecraft:stone" -> Deposit.Kind.STONE;
			case "minecraft:cobblestone" -> Deposit.Kind.COBBLE;
			default -> Deposit.Kind.OTHER;
		};
	}

	/** El inventario sin ventana abierta. */
	private List<Deposit.Stack> carried() {
		List<Deposit.Stack> stacks = new ArrayList<>();
		var items = mc.player().getInventory().getNonEquipmentItems();
		for (int slot = 0; slot < items.size(); slot++) add(stacks, slot, items.get(slot));
		return stacks;
	}

	private Map<String, Integer> counts() {
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (ItemStack item : mc.player().getInventory().getNonEquipmentItems()) {
			if (!item.isEmpty()) counts.merge(item.typeHolder().getRegisteredName(), item.getCount(), Integer::sum);
		}
		return counts;
	}

	private int free() {
		return free(mc.player());
	}

	/** Casillas libres del inventario. */
	static int free(Game.Body player) {
		return (int) player.getInventory().getNonEquipmentItems().stream().filter(ItemStack::isEmpty).count();
	}

	private String inventoryText() {
		return mc.player().getInventory().getNonEquipmentItems().stream().filter(item -> !item.isEmpty())
			.map(item -> item.typeHolder().getRegisteredName() + " x" + item.getCount()).toList().toString();
	}

	private static void add(List<Deposit.Stack> stacks, int slot, ItemStack item) {
		if (item.isEmpty()) return;
		// La poción del servidor puede no traer `POTION_CONTENTS`. Las cajas de shulker no se entregan nunca.
		Deposit.Kind kind = shulker(item) || item.has(DataComponents.TOOL) || item.has(DataComponents.FOOD) || item.has(DataComponents.POTION_CONTENTS)
			|| ConsumeTask.potion(item)
			? Deposit.Kind.KEEP
			: kindOf(item);
		stacks.add(new Deposit.Stack(slot, kind, item.getCount()));
	}
}
