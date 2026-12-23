package dev.miningprobe;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Convierte objetos del juego en JSON compacto. */
final class Describe {
	private static final int MAX_TEXT = 400;

	private Describe() {}

	static JsonArray pos(BlockPos pos) {
		return array(pos.getX(), pos.getY(), pos.getZ());
	}

	static JsonArray vec(Vec3 v) {
		return array(round(v.x), round(v.y), round(v.z));
	}

	static JsonArray array(Number... values) {
		JsonArray array = new JsonArray(values.length);
		for (Number value : values) array.add(value);
		return array;
	}

	static double round(double value) {
		return Math.round(value * 1000) / 1000.0;
	}

	/** Incluye las propiedades: Nexo representa bloques propios con estados de bloques vanilla. */
	static String state(BlockState state) {
		String text = state.toString();
		int name = text.indexOf('{');
		int end = text.indexOf('}');
		return name >= 0 && end > name ? text.substring(name + 1, end) + text.substring(end + 1) : text;
	}

	static String key(Holder<?> holder) {
		return holder.unwrapKey().map(k -> k.identifier().toString()).orElse("(sin registro)");
	}

	static String text(Component component) {
		return limit(component.getString());
	}

	static String limit(String text) {
		return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT) + "…";
	}

	private static boolean isChanged(ItemStack stack, DataComponentType<?> type) {
		return !Objects.equals(stack.get(type), stack.getPrototype().get(type));
	}

	static JsonObject item(ItemStack stack) {
		JsonObject json = new JsonObject();
		json.addProperty("id", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
		if (stack.getCount() != 1) json.addProperty("count", stack.getCount());
		if (stack.isDamageableItem()) json.addProperty("damage", stack.getDamageValue() + "/" + stack.getMaxDamage());
		// Componentes que distinguen un objeto personalizado de uno vanilla.
		if (isChanged(stack, DataComponents.ITEM_MODEL)) {
			json.addProperty("model", String.valueOf(stack.get(DataComponents.ITEM_MODEL)));
		}
		if (stack.has(DataComponents.CUSTOM_MODEL_DATA)) {
			json.addProperty("modelData", limit(String.valueOf(stack.get(DataComponents.CUSTOM_MODEL_DATA))));
		}
		if (stack.has(DataComponents.CUSTOM_DATA)) {
			json.addProperty("customData", limit(String.valueOf(stack.get(DataComponents.CUSTOM_DATA))));
		}
		if (stack.has(DataComponents.CUSTOM_NAME) || isChanged(stack, DataComponents.ITEM_NAME)) {
			json.addProperty("name", text(stack.getHoverName()));
		}
		if (stack.isEnchanted()) {
			JsonObject enchantments = new JsonObject();
			stack.getEnchantments().entrySet().forEach(e -> enchantments.addProperty(key(e.getKey()), e.getIntValue()));
			json.add("enchantments", enchantments);
		}
		var potion = stack.get(DataComponents.POTION_CONTENTS);
		if (potion != null) {
			JsonArray effects = new JsonArray();
			potion.getAllEffects().forEach(e -> effects.add(key(e.getEffect()) + " " + e.getAmplifier() + " " + e.getDuration()));
			json.add("effects", effects);
		}
		var container = stack.get(DataComponents.CONTAINER);
		if (container != null) {
			json.addProperty("containerStacks", Compat.filledSlots(container));
		}
		return json;
	}
}
