package dev.benchclient.simgame.container;

import dev.benchclient.simgame.VanillaData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Montones por su nombre registrado. */
public final class Items {
	private Items() {}

	public static ItemStack stack(String id, int count) {
		VanillaData.start();
		return new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(id)), count);
	}

	/** Una caja de shulker con nombre: una mochila. */
	public static ItemStack pack(String name) {
		ItemStack box = stack("minecraft:shulker_box", 1);
		box.set(DataComponents.CUSTOM_NAME, Component.literal(name));
		return box;
	}
}
