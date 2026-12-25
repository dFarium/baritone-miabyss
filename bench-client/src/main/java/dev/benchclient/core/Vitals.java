package dev.benchclient.core;

import com.google.gson.JsonObject;

/**
 * Cómo está el jugador, para el latido. Lo que no se sabe va como null y no se envía. Los valores se acotan aquí:
 * el orquestador rechaza un latido fuera de rango, y un latido rechazado no renueva el plazo del sector.
 */
public record Vitals(int x, int y, int z, float health, int food, int freeSlots, int hasteTicks, Double pickDurability,
	int potions, int foodItems, Integer packFreeSlots) {
	/** Un día: una prisa sin fin no tiene segundos que contar. */
	private static final int HASTE_SECONDS = 86_400;

	public JsonObject json() {
		JsonObject position = new JsonObject();
		position.addProperty("x", x);
		position.addProperty("y", y);
		position.addProperty("z", z);
		JsonObject body = new JsonObject();
		body.add("position", position);
		// Hacia arriba: con medio corazón todavía se está vivo.
		body.addProperty("health", Math.clamp((int) Math.ceil(health), 0, 20));
		body.addProperty("food", Math.clamp(food, 0, 20));
		body.addProperty("freeSlots", Math.clamp(freeSlots, 0, 36));
		body.addProperty("hasteSeconds", Math.clamp(hasteTicks / 20, 0, HASTE_SECONDS));
		if (pickDurability != null) body.addProperty("pickDurability", Math.clamp((int) Math.floor(pickDurability), 0, 100));
		body.addProperty("potions", Math.clamp(potions, 0, 36 * 64));
		body.addProperty("foodItems", Math.clamp(foodItems, 0, 36 * 64));
		if (packFreeSlots != null) body.addProperty("packFreeSlots", Math.clamp(packFreeSlots, 0, 36 * 27));
		return body;
	}
}
