package dev.benchclient.simgame.container;

import dev.benchclient.core.Compact;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Lo que el worker ve: sus propios menús, donde su clic se nota al momento y la respuesta del servidor llega con
 * retraso. Los métodos son los que pide `Game`.
 */
public final class ContainerClient {
	private final ContainerServer.User user;
	private final Inventory inventory;
	private final InventoryMenu own;
	private AbstractContainerMenu menu;
	private int state;
	private long now;
	private final Set<String> recipes = new HashSet<>();

	/** `inventory`: el del jugador simulado, el que el worker lee sin abrir nada. */
	public ContainerClient(ContainerServer.User user, Inventory inventory) {
		this.user = user;
		this.inventory = inventory;
		own = Menus.inventory(inventory);
		menu = own;
	}

	/** Aplica lo que llega en este tick; antes de que decida el worker. */
	public void tick(long tick) {
		now = tick;
		user.down.deliver(tick, this::apply);
	}

	public AbstractContainerMenu containerMenu() {
		return menu;
	}

	public InventoryMenu inventoryMenu() {
		return own;
	}

	/** Clic derecho en un cofre o una mesa; quien llama ya comprobó que se ve y se alcanza. */
	public void use(BlockPos pos) {
		user.up.send(now, new Wire.Use(pos.immutable()));
	}

	public void handleContainerInput(int window, int slot, int button, ContainerInput input) {
		if (window != menu.containerId) return;
		List<ItemStack> before = new ArrayList<>(menu.slots.size());
		menu.slots.forEach(each -> before.add(each.getItem().copy()));
		Menus.click(menu, inventory, slot, button, input, item -> {});
		Map<Integer, ItemStack> predicted = new LinkedHashMap<>();
		for (int i = 0; i < menu.slots.size(); i++) {
			ItemStack after = menu.getSlot(i).getItem();
			if (!ItemStack.matches(before.get(i), after)) predicted.put(i, after.copy());
		}
		user.up.send(now, new Wire.Click(window, slot, button, input, state, predicted, menu.getCarried().copy()));
	}

	public boolean placeRecipe(String block, int ingredients) {
		if (ingredients != Compact.PER_BLOCK || !(menu instanceof Menus.Table) || !recipes.contains(block)) return false;
		user.up.send(now, new Wire.Place(menu.containerId, block));
		return true;
	}

	public void closeContainer() {
		if (menu == own) return;
		user.up.send(now, new Wire.Close(menu.containerId));
		menu = own;
	}

	private void apply(Wire.Down message) {
		switch (message) {
			case Wire.Open open -> menu = switch (open.screen()) {
				case CHEST -> open.rows() == 6 ? ChestMenu.sixRows(open.window(), inventory, new SimpleContainer(54))
					: ChestMenu.threeRows(open.window(), inventory, new SimpleContainer(27));
				case SHULKER -> new ShulkerBoxMenu(open.window(), inventory, new SimpleContainer(27));
				case CRAFTING -> new Menus.Table(open.window(), inventory);
			};
			case Wire.Content content -> {
				// De una ventana ya cerrada no se aplica nada, como en el juego.
				if (content.window() != menu.containerId) return;
				for (int i = 0; i < content.slots().size(); i++) menu.getSlot(i).set(content.slots().get(i));
				menu.setCarried(content.carried());
				state = content.state();
			}
			case Wire.SetSlot set -> {
				AbstractContainerMenu target = set.window() == own.containerId ? own : set.window() == menu.containerId ? menu : null;
				if (target == null) return;
				target.getSlot(set.slot()).set(set.item());
				state = set.state();
			}
			case Wire.Carried carried -> menu.setCarried(carried.item());
			case Wire.Unlock unlock -> recipes.add(unlock.block());
		}
	}
}
