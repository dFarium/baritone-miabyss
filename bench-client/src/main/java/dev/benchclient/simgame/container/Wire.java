package dev.benchclient.simgame.container;

import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

/** Lo que viaja entre el cliente y el servidor. Los montones van copiados: nadie comparte objetos con el otro lado. */
final class Wire {
	private Wire() {}

	enum Screen { CHEST, SHULKER, CRAFTING }

	sealed interface Up {}

	/** Clic derecho en el bloque de un cofre o de una mesa. */
	record Use(BlockPos pos) implements Up {}

	/** `predicted`: las casillas que el cliente cambió al predecir, y el cursor que le quedó. */
	record Click(int window, int slot, int button, ContainerInput input, int state, Map<Integer, ItemStack> predicted,
			ItemStack carried) implements Up {}

	record Place(int window, String block) implements Up {}

	record Close(int window) implements Up {}

	sealed interface Down {}

	record Open(int window, Screen screen, int rows) implements Down {}

	record Content(int window, int state, List<ItemStack> slots, ItemStack carried) implements Down {}

	record SetSlot(int window, int state, int slot, ItemStack item) implements Down {}

	record Carried(ItemStack item) implements Down {}

	/** El libro ya deja colocar ese bloque. */
	record Unlock(String block) implements Down {}
}
