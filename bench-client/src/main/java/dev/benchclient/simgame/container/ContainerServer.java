package dev.benchclient.simgame.container;

import dev.benchclient.core.Compact;
import dev.benchclient.sim.DelayLine;
import dev.benchclient.simgame.VanillaData;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/**
 * El lado del servidor: cofres, mesas, inventarios y las reglas del plugin ShulkerPacks (docs/17-mochilas.md) para todos
 * los jugadores de una simulación. Un `tick` atiende lo que llega, ejecuta lo aplazado y manda lo que cambió respecto a
 * lo que cree que tiene cada cliente.
 */
public final class ContainerServer {
	/** El plugin abre la mochila y la guarda un tick después del clic. */
	private static final int PLUGIN_TICKS = 1;
	private static final int PACK_SLOTS = 27;

	/** Un jugador visto por el servidor. */
	public final class User {
		private final String name;
		private final Inventory inventory = new Inventory(null, new EntityEquipment());
		private final InventoryMenu own = Menus.inventory(inventory);
		private AbstractContainerMenu menu = own;
		private int windows;
		private int state;
		/** Lo que el cliente tiene, según el servidor: del inventario por índice; del resto de la ventana, por casilla. */
		private final ItemStack[] knownInventory = empty(64);
		private ItemStack[] knownTop = empty(64);
		private ItemStack knownCarried = ItemStack.EMPTY;
		private final Set<String> unlocked = new HashSet<>();
		/** La mochila abierta: el mismo montón que está en el inventario. */
		private ItemStack pack;
		private SimpleContainer packView;
		final DelayLine<Wire.Up> up;
		final DelayLine<Wire.Down> down;

		private User(String name, int upTicks, int downTicks) {
			this.name = name;
			up = new DelayLine<>(upTicks);
			down = new DelayLine<>(downTicks);
		}

		/** Al empezar, los dos lados llevan lo mismo: el servidor copia el del cliente y lo da por sabido. */
		public void load(Inventory client) {
			for (int i = 0; i < 36; i++) {
				inventory.setItem(i, client.getItem(i).copy());
				knownInventory[i] = client.getItem(i).copy();
			}
		}

		/** Vuelve a mandar una casilla: el cliente predijo algo que no ocurrió. */
		public void resend(int slot) {
			knownInventory[slot] = null;
		}

		/** El inventario real, para prepararlo y comprobarlo. */
		public Inventory inventory() {
			return inventory;
		}
	}

	private record Task(long due, Runnable run) {}

	private final Map<String, User> users = new LinkedHashMap<>();
	private final Map<BlockPos, SimpleContainer> chests = new HashMap<>();
	private final Set<BlockPos> tables = new HashSet<>();
	private final ArrayDeque<Task> tasks = new ArrayDeque<>();
	private BiConsumer<String, ItemStack> dropped = (user, item) -> {};
	/** Lo que se registra: aperturas, bloqueos del plugin y clics ignorados. */
	private BiConsumer<String, String> log = (user, what) -> {};
	private long now;

	public ContainerServer() {
		VanillaData.start();
	}

	/** `upTicks` y `downTicks`: lo que tarda en llegar cada sentido; su suma es la ida y vuelta. */
	public User join(String name, int upTicks, int downTicks) {
		User user = new User(name, upTicks, downTicks);
		users.put(name, user);
		return user;
	}

	/** `size` 27 o 54. Devuelve el contenido, que comparten todos los que lo abren. */
	public SimpleContainer chest(BlockPos pos, int size) {
		return chests.computeIfAbsent(pos.immutable(), at -> new SimpleContainer(size));
	}

	public void table(BlockPos pos) {
		tables.add(pos.immutable());
	}

	/** Lo que alguien suelta al mundo: tirado con un clic o sin sitio al cerrar. La física la pone quien lo reciba. */
	/** Hay un cofre o una mesa en esa casilla. */
	public boolean container(BlockPos pos) {
		return chests.containsKey(pos) || tables.contains(pos);
	}

	public void onDrop(BiConsumer<String, ItemStack> action) {
		dropped = action;
	}

	public void onLog(BiConsumer<String, String> action) {
		log = action;
	}

	/**
	 * Recoger del suelo: mete lo que quepa (primero la mano, luego la mano izquierda, los montones iguales y la primera
	 * casilla libre), se lo resta a `item` y devuelve cuánto entró.
	 */
	public int pickUp(User user, ItemStack item) {
		int before = item.getCount();
		Inventory inventory = user.inventory;
		while (!item.isEmpty()) {
			int slot = room(inventory, inventory.getSelectedSlot(), item) ? inventory.getSelectedSlot() : room(inventory, 40, item) ? 40 : -1;
			for (int i = 0; slot < 0 && i < 36; i++) if (room(inventory, i, item)) slot = i;
			for (int i = 0; slot < 0 && i < 36; i++) if (inventory.getItem(i).isEmpty()) slot = i;
			if (slot < 0) break;
			ItemStack held = inventory.getItem(slot);
			int put = Math.min(item.getCount(), item.getMaxStackSize() - held.getCount());
			inventory.setItem(slot, item.copyWithCount(held.getCount() + put));
			item.shrink(put);
		}
		return before - item.getCount();
	}

	private static boolean room(Inventory inventory, int slot, ItemStack item) {
		ItemStack held = inventory.getItem(slot);
		return !held.isEmpty() && ItemStack.isSameItemSameComponents(held, item) && held.getCount() < held.getMaxStackSize();
	}

	public void tick(long tick) {
		now = tick;
		while (!tasks.isEmpty() && tasks.peek().due <= now) tasks.poll().run.run();
		for (User user : users.values()) user.up.deliver(now, message -> handle(user, message));
		for (User user : users.values()) {
			broadcast(user);
			unlock(user);
		}
	}

	private void later(Runnable run) {
		tasks.add(new Task(now + PLUGIN_TICKS, run));
	}

	private void handle(User user, Wire.Up message) {
		switch (message) {
			case Wire.Use use -> use(user, use.pos());
			case Wire.Click click -> click(user, click);
			case Wire.Place place -> place(user, place);
			case Wire.Close close -> {
				if (close.window() == user.menu.containerId && user.menu != user.own) close(user);
			}
		}
		broadcast(user);
	}

	private void use(User user, BlockPos pos) {
		SimpleContainer chest = chests.get(pos);
		if (chest != null) {
			int rows = chest.getContainerSize() / 9;
			open(user, window -> rows == 6 ? ChestMenu.sixRows(window, user.inventory, chest) : ChestMenu.threeRows(window, user.inventory, chest),
				Wire.Screen.CHEST, rows);
		} else if (tables.contains(pos)) {
			open(user, window -> new Menus.Table(window, user.inventory), Wire.Screen.CRAFTING, 0);
		}
	}

	private void open(User user, java.util.function.IntFunction<AbstractContainerMenu> menu, Wire.Screen screen, int rows) {
		if (user.menu != user.own) close(user);
		user.windows = user.windows % 100 + 1;
		user.menu = menu.apply(user.windows);
		user.knownTop = empty(user.menu.slots.size());
		user.down.send(now, new Wire.Open(user.windows, screen, rows));
		sendAll(user);
		log.accept(user.name, "abre " + screen);
	}

	private void close(User user) {
		if (user.pack != null) {
			save(user);
			user.pack = null;
			user.packView = null;
		}
		ItemStack carried = user.menu.getCarried();
		user.menu.setCarried(ItemStack.EMPTY);
		giveBack(user, carried);
		if (user.menu instanceof Menus.Table table) clearGrid(user, table);
		user.menu = user.own;
	}

	private void giveBack(User user, ItemStack item) {
		if (item.isEmpty()) return;
		pickUp(user, item);
		if (!item.isEmpty()) dropped.accept(user.name, item.copy());
	}

	private void clearGrid(User user, Menus.Table table) {
		for (int i = 1; i <= Menus.GRID; i++) giveBack(user, table.getSlot(i).remove(64));
		table.getSlot(Menus.RESULT).set(ItemStack.EMPTY);
	}

	private void click(User user, Wire.Click click) {
		AbstractContainerMenu menu = user.menu;
		if (click.window() != menu.containerId) {
			log.accept(user.name, "clic en una ventana que ya no está: " + click.window());
			return;
		}
		boolean stale = click.state() != user.state;
		if (plugin(user, click)) {
			do {
				Menus.click(menu, user.inventory, click.slot(), click.button(), click.input(), item -> dropped.accept(user.name, item));
			} while (click.input() == ContainerInput.QUICK_MOVE && menu instanceof Menus.Table table && click.slot() == Menus.RESULT
				&& refill(user, table));
			later(() -> {
				if (user.pack == null) return;
				save(user);
				// `saveShulker` termina en `updateInventory`: la ventana entera, con otro número de estado.
				sendAll(user);
			});
		}
		// El servidor anota lo que el cliente dice tener: solo corregirá lo que no coincida.
		click.predicted().forEach((slot, item) -> known(user, menu.getSlot(slot), item));
		user.knownCarried = click.carried();
		// `handleContainerClick`: con el número de estado atrasado se reenvía todo (`broadcastFullState`).
		if (stale) sendAll(user);
	}

	private boolean refill(User user, Menus.Table table) {
		boolean more = recompute(table);
		result(user, table);
		return more;
	}

	/** Las reglas de ShulkerPacks antes de un clic. False si el plugin lo cancela. */
	private boolean plugin(User user, Wire.Click click) {
		Slot slot = user.menu.getSlot(click.slot());
		ItemStack current = slot.getItem();
		boolean right = click.input() == ContainerInput.PICKUP && click.button() == 1;
		// Con `allowMultiplePlayers: false`, ningún clic sobre una mochila igual a una abierta por cualquiera.
		if (!current.isEmpty() && users.values().stream().anyMatch(other -> other.pack != null && ItemStack.isSameItemSameComponents(other.pack, current))) {
			log.accept(user.name, "mochila bloqueada: igual a una abierta");
			return false;
		}
		if (!right || !shulker(current) || slot.container != user.inventory) return true;
		ItemStack box = current;
		later(() -> openPack(user, box));
		return false;
	}

	private void openPack(User user, ItemStack box) {
		SimpleContainer view = new SimpleContainer(PACK_SLOTS);
		NonNullList<ItemStack> content = NonNullList.withSize(PACK_SLOTS, ItemStack.EMPTY);
		box.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyInto(content);
		for (int i = 0; i < PACK_SLOTS; i++) view.setItem(i, content.get(i));
		open(user, window -> new ShulkerBoxMenu(window, user.inventory, view), Wire.Screen.SHULKER, 3);
		user.pack = box;
		user.packView = view;
	}

	private void save(User user) {
		if (user.pack == null) return;
		List<ItemStack> content = new ArrayList<>();
		for (int i = 0; i < PACK_SLOTS; i++) content.add(user.packView.getItem(i).copy());
		user.pack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(content));
	}

	static boolean shulker(ItemStack item) {
		return item.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock;
	}

	/** El libro coloca la receta con todo lo que quepa (`useMaxItems`). Sin 9 del material, solo vacía la cuadrícula. */
	private void place(User user, Wire.Place place) {
		if (place.window() != user.menu.containerId || !(user.menu instanceof Menus.Table table) || !user.unlocked.contains(place.block())) return;
		String material = material(place.block());
		clearGrid(user, table);
		var items = user.inventory.getNonEquipmentItems();
		int total = items.stream().filter(item -> usable(item, material)).mapToInt(ItemStack::getCount).sum();
		int each = Math.min(total / Menus.GRID, 64);
		if (each == 0) {
			log.accept(user.name, "receta sin ingredientes: " + place.block());
			return;
		}
		for (int cell = 1; cell <= Menus.GRID; cell++) {
			int left = each;
			ItemStack placed = ItemStack.EMPTY;
			for (int i = 0; i < items.size() && left > 0; i++) {
				ItemStack item = items.get(i);
				if (!usable(item, material)) continue;
				int take = Math.min(left, item.getCount());
				placed = item.copyWithCount(each - left + take);
				item.shrink(take);
				left -= take;
			}
			table.getSlot(cell).set(placed);
		}
		recompute(table);
		result(user, table);
	}

	/** `slotChangedCraftingGrid`: el resultado sale en su propio paquete en cuanto cambia la cuadrícula. */
	private void result(User user, Menus.Table table) {
		ItemStack item = table.getSlot(Menus.RESULT).getItem().copy();
		known(user, table.getSlot(Menus.RESULT), item);
		user.down.send(now, new Wire.SetSlot(table.containerId, ++user.state, Menus.RESULT, item.copy()));
	}

	/** El resultado según la cuadrícula; solo existen las recetas de 9 en 9 de `Compact`. */
	private static boolean recompute(Menus.Table table) {
		ItemStack first = table.getSlot(1).getItem();
		String material = first.isEmpty() ? null : first.typeHolder().getRegisteredName();
		String block = material == null ? null : Compact.BLOCKS.get(material);
		for (int cell = 1; block != null && cell <= Menus.GRID; cell++) if (!usable(table.getSlot(cell).getItem(), material)) block = null;
		table.getSlot(Menus.RESULT).set(block == null ? ItemStack.EMPTY : Items.stack(block, 1));
		return block != null;
	}

	private static boolean usable(ItemStack item, String material) {
		// `Inventory.isUsableForCrafting`: ni gastado, ni encantado, ni con nombre.
		return !item.isEmpty() && !item.isDamaged() && !item.isEnchanted() && !item.has(DataComponents.CUSTOM_NAME)
			&& item.typeHolder().getRegisteredName().equals(material);
	}

	private static String material(String block) {
		return Compact.BLOCKS.entrySet().stream().filter(entry -> entry.getValue().equals(block)).map(Map.Entry::getKey).findFirst().orElse(null);
	}

	private void unlock(User user) {
		for (ItemStack item : user.inventory.getNonEquipmentItems()) {
			String block = item.isEmpty() ? null : Compact.BLOCKS.get(item.typeHolder().getRegisteredName());
			if (block != null && user.unlocked.add(block)) user.down.send(now, new Wire.Unlock(block));
		}
	}

	private static void known(User user, Slot slot, ItemStack item) {
		if (slot.container == user.inventory) user.knownInventory[slot.getContainerSlot()] = item;
		else user.knownTop[slot.index] = item;
	}

	private void sendAll(User user) {
		List<ItemStack> slots = new ArrayList<>(user.menu.slots.size());
		for (Slot slot : user.menu.slots) {
			ItemStack item = slot.getItem().copy();
			slots.add(item.copy());
			known(user, slot, item);
		}
		user.knownCarried = user.menu.getCarried().copy();
		user.down.send(now, new Wire.Content(user.menu.containerId, ++user.state, slots, user.knownCarried.copy()));
	}

	private void broadcast(User user) {
		for (Slot slot : user.menu.slots) {
			ItemStack known = slot.container == user.inventory ? user.knownInventory[slot.getContainerSlot()] : user.knownTop[slot.index];
			if (known != null && ItemStack.matches(known, slot.getItem())) continue;
			ItemStack item = slot.getItem().copy();
			known(user, slot, item);
			user.down.send(now, new Wire.SetSlot(user.menu.containerId, ++user.state, slot.index, item.copy()));
		}
		if (!ItemStack.matches(user.knownCarried, user.menu.getCarried())) {
			user.knownCarried = user.menu.getCarried().copy();
			user.down.send(now, new Wire.Carried(user.knownCarried.copy()));
		}
	}

	private static ItemStack[] empty(int size) {
		ItemStack[] items = new ItemStack[size];
		Arrays.fill(items, ItemStack.EMPTY);
		return items;
	}
}
