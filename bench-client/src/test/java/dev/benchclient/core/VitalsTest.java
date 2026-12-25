package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class VitalsTest {
	@Test
	void loQueNoSeSabeNoViajaYLoDemasSeAcota() {
		JsonObject body = new Vitals(1, -2, 3, 0.5f, 25, 40, Integer.MAX_VALUE, null, 3, 32, null).json();
		assertEquals(JsonParser.parseString("{\"position\":{\"x\":1,\"y\":-2,\"z\":3},\"health\":1,\"food\":20,\"freeSlots\":36,"
			+ "\"hasteSeconds\":86400,\"potions\":3,\"foodItems\":32}"), body);
		assertFalse(body.has("pickDurability"));
		JsonObject full = new Vitals(0, 0, 0, 20, 18, 5, 1_000, 63.9, 0, 0, 108).json();
		assertEquals(63, full.get("pickDurability").getAsInt());
		assertEquals(108, full.get("packFreeSlots").getAsInt());
		assertEquals(50, full.get("hasteSeconds").getAsInt());
	}
}
