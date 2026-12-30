package dev.benchclient.simgame.body;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Consumable;

/** Lo que hace el servidor al terminar de comer o beber. Pide `VanillaData.start()` antes. */
public final class Consumption {
	private Consumption() {
	}

	/** Ticks que hay que mantener la tecla; 0 si no se consume. Con la comida llena no se puede comer pan. */
	public static int useTicks(ItemStack stack, Hunger hunger) {
		Consumable consumable = stack.get(DataComponents.CONSUMABLE);
		if (consumable == null) return 0;
		var food = stack.get(DataComponents.FOOD);
		if (food != null && !food.canAlwaysEat() && hunger.food() >= 20) return 0;
		return consumable.consumeTicks();
	}

	/**
	 * Gasta una unidad, aplica comida y efectos de poción y devuelve lo que queda en la mano; de una poción, el frasco.
	 * Los efectos de la comida y las pociones propias del plugin del servidor no se aplican.
	 */
	public static ItemStack finish(ItemStack stack, Hunger hunger, Effects effects) {
		var food = stack.get(DataComponents.FOOD);
		if (food != null) hunger.eat(food.nutrition(), food.saturation());
		var potion = stack.get(DataComponents.POTION_CONTENTS);
		if (potion != null) {
			for (var effect : potion.getAllEffects()) {
				effects.apply(effect.getEffect().getRegisteredName(), effect.getAmplifier(), effect.getDuration());
			}
			return new ItemStack(Items.GLASS_BOTTLE);
		}
		ItemStack rest = stack.copy();
		rest.shrink(1);
		return rest;
	}
}
