package dev.benchclient.simgame.container;

import java.util.function.Consumer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Los menús del juego sin jugador y lo que hace un clic en ellos; lo usan el servidor y la predicción del cliente. Las
 * casillas y el paso con mayúsculas son los de las clases del juego. `clicked` del juego pide un jugador dentro de un
 * mundo, así que los demás clics se escriben aquí.
 */
final class Menus {
	static final int RESULT = CraftingMenu.RESULT_SLOT;
	static final int GRID = 9;

	private Menus() {}

	/** La mesa del juego, con acceso a su forma de repartir un montón. */
	static final class Table extends CraftingMenu {
		Table(int window, Inventory inventory) {
			super(window, inventory);
		}

		/**
		 * Recoge un resultado con mayúsculas: pasa al inventario y gasta uno de cada casilla de la cuadrícula. False si no
		 * había resultado o no cabía entero.
		 */
		boolean craft() {
			ItemStack result = getSlot(RESULT).getItem();
			if (result.isEmpty() || !fits(result)) return false;
			moveItemStackTo(result.copy(), GRID + 1, slots.size(), true);
			for (int i = 1; i <= GRID; i++) getSlot(i).getItem().shrink(1);
			getSlot(RESULT).set(ItemStack.EMPTY);
			return true;
		}

		private boolean fits(ItemStack result) {
			return slots.subList(GRID + 1, slots.size()).stream().map(Slot::getItem)
				.anyMatch(held -> held.isEmpty() || ItemStack.isSameItemSameComponents(held, result) && held.getCount() < held.getMaxStackSize());
		}
	}

	/** El inventario sin ventana. Su cuadrícula de 2 × 2 no se usa: al cambiar, el juego pediría el mundo del jugador. */
	static final class Own extends InventoryMenu {
		private Own(Inventory inventory) {
			super(inventory, true, null);
		}

		@Override
		public void slotsChanged(Container container) {}
	}

	static InventoryMenu inventory(Inventory inventory) {
		return new Own(inventory);
	}

	/** Los tipos que el worker usa; lo demás falla en vez de inventarse. */
	static void click(AbstractContainerMenu menu, Inventory inventory, int index, int button, ContainerInput input, Consumer<ItemStack> drop) {
		Slot slot = menu.getSlot(index);
		ItemStack held = slot.getItem();
		switch (input) {
			case PICKUP -> pickup(menu, slot, button);
			case QUICK_MOVE -> {
				if (menu instanceof Table table && index == RESULT) table.craft();
				else if (menu instanceof InventoryMenu) throw new UnsupportedOperationException("no simulado: mayúsculas en el inventario");
				else {
					ItemStack moved = menu.quickMoveStack(null, index);
					while (!moved.isEmpty() && ItemStack.isSameItem(slot.getItem(), moved)) moved = menu.quickMoveStack(null, index);
				}
			}
			case SWAP -> {
				ItemStack hotbar = inventory.getItem(button);
				if (held.isEmpty() && hotbar.isEmpty() || !hotbar.isEmpty() && !slot.mayPlace(hotbar)) return;
				inventory.setItem(button, held);
				slot.set(hotbar);
			}
			case THROW -> {
				if (!menu.getCarried().isEmpty() || held.isEmpty()) return;
				drop.accept(slot.remove(button == 0 ? 1 : held.getCount()));
			}
			default -> throw new UnsupportedOperationException("no simulado: clic " + input);
		}
	}

	private static void pickup(AbstractContainerMenu menu, Slot slot, int button) {
		ItemStack held = slot.getItem();
		ItemStack carried = menu.getCarried();
		if (carried.isEmpty()) {
			if (!held.isEmpty()) menu.setCarried(slot.remove(button == 0 ? held.getCount() : (held.getCount() + 1) / 2));
		} else if (held.isEmpty() || ItemStack.isSameItemSameComponents(held, carried)) {
			if (!slot.mayPlace(carried)) return;
			int room = Math.min(carried.getMaxStackSize(), slot.getMaxStackSize(carried)) - held.getCount();
			int put = Math.min(button == 0 ? carried.getCount() : 1, room);
			if (put <= 0) return;
			slot.set(carried.copyWithCount(held.getCount() + put));
			carried.shrink(put);
		} else if (slot.mayPlace(carried)) {
			slot.set(carried);
			menu.setCarried(held);
		}
	}

}
