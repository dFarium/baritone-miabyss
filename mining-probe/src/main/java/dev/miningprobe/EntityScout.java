package dev.miningprobe;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Anota cómo se presenta cada entidad cercana, para aprender a reconocer los mobs personalizados:
 * un mismo mob suele ser una entidad base invisible más varias piezas `item_display`.
 * Los jugadores, y lo que llevan encima, no se registran.
 */
final class EntityScout {
	private static final double RADIUS = 32;
	private static final int SCAN_TICKS = 5;
	private static final int TRACK_TICKS = 20;

	private static final Map<Integer, String> KNOWN = new HashMap<>();

	private EntityScout() {}

	static void reset() {
		KNOWN.clear();
	}

	static void tick(ClientLevel level, LocalPlayer player) {
		if (ProbeLog.clientTick % SCAN_TICKS != 0) return;
		boolean track = ProbeLog.clientTick % TRACK_TICKS == 0;
		Set<Integer> present = new HashSet<>();
		JsonObject positions = new JsonObject();
		for (Entity entity : level.entitiesForRendering()) {
			if (entity.getRootVehicle() instanceof Player || entity instanceof Player) continue;
			if (entity.distanceToSqr(player) > RADIUS * RADIUS) continue;
			int id = entity.getId();
			present.add(id);
			JsonObject description = describe(entity);
			String signature = description.toString();
			String before = KNOWN.put(id, signature);
			if (!signature.equals(before)) {
				JsonObject e = ProbeLog.event("entity");
				e.addProperty("id", id);
				e.addProperty("new", before == null);
				e.add("pos", Describe.vec(entity.position()));
				e.add("data", description);
				ProbeLog.write(e);
			}
			// ModelEngine no envía la entidad real del mob: se sigue el soporte que lleva sus piezas.
			if (track && (entity instanceof LivingEntity || carriesDisplay(entity))) {
				positions.add(Integer.toString(id), Describe.vec(entity.position()));
			}
		}
		JsonArray gone = new JsonArray();
		KNOWN.keySet().removeIf(id -> {
			if (present.contains(id)) return false;
			gone.add(id);
			return true;
		});
		if (!gone.isEmpty()) {
			JsonObject e = ProbeLog.event("entityGone");
			e.add("ids", gone);
			ProbeLog.write(e);
		}
		if (!positions.isEmpty()) {
			JsonObject e = ProbeLog.event("entityTrack");
			e.add("own", Describe.vec(player.position()));
			e.add("positions", positions);
			ProbeLog.write(e);
		}
	}

	private static boolean carriesDisplay(Entity entity) {
		return entity.getPassengers().stream().anyMatch(Display.class::isInstance);
	}

	private static JsonObject describe(Entity entity) {
		JsonObject json = new JsonObject();
		json.addProperty("entity", BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
		json.addProperty("class", entity.getType().getCategory().getName());
		if (entity.getCustomName() != null) json.addProperty("name", Describe.text(entity.getCustomName()));
		if (entity.isInvisible()) json.addProperty("invisible", true);
		if (entity.isSilent()) json.addProperty("silent", true);
		if (entity.isNoGravity()) json.addProperty("noGravity", true);
		json.add("size", Describe.array(Describe.round(entity.getBbWidth()), Describe.round(entity.getBbHeight())));
		if (entity.getVehicle() != null) json.addProperty("vehicle", entity.getVehicle().getId());
		if (!entity.getPassengers().isEmpty()) {
			JsonArray passengers = new JsonArray();
			entity.getPassengers().forEach(p -> passengers.add(p.getId()));
			json.add("passengers", passengers);
		}
		if (entity instanceof ItemEntity item) json.add("item", Describe.item(item.getItem()));
		if (entity instanceof Display.ItemDisplay display) {
			var state = display.itemRenderState();
			if (state != null && !state.itemStack().isEmpty()) json.add("item", Describe.item(state.itemStack()));
		}
		if (entity instanceof Display.TextDisplay display) {
			var state = display.textRenderState();
			if (state != null) json.addProperty("text", Describe.text(state.text()));
		}
		if (entity instanceof LivingEntity living) living(json, living);
		return json;
	}

	private static void living(JsonObject json, LivingEntity living) {
		json.addProperty("health", living.getHealth());
		json.addProperty("maxHealth", living.getMaxHealth());
		if (living.getScale() != 1) json.addProperty("scale", living.getScale());
		if (living.getAttributes().hasAttribute(Attributes.MOVEMENT_SPEED)) {
			json.addProperty("speed", Describe.round(living.getAttributeValue(Attributes.MOVEMENT_SPEED)));
		}
		if (living instanceof net.minecraft.world.entity.Mob mob && mob.isAggressive()) json.addProperty("aggressive", true);
		JsonObject equipment = new JsonObject();
		for (EquipmentSlot slot : EquipmentSlot.values()) {
			ItemStack stack = living.getItemBySlot(slot);
			if (!stack.isEmpty()) equipment.add(slot.getName(), Describe.item(stack));
		}
		if (!equipment.isEmpty()) json.add("equipment", equipment);
	}
}
