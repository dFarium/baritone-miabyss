package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class DiffsTest {
	private static JsonObject json(String text) {
		return JsonParser.parseString(text).getAsJsonObject();
	}

	@Test
	void onlyChangedFieldsAndNullForTheOnesThatDisappear() {
		Diffs.Fields fields = new Diffs.Fields();
		JsonObject first = new JsonObject();
		fields.add(first, json("{\"a\":1,\"b\":[1,2],\"parcial\":[0,0,0]}"));
		assertEquals("{\"a\":1,\"b\":[1,2],\"parcial\":[0,0,0]}", first.toString());
		JsonObject second = new JsonObject();
		fields.add(second, json("{\"a\":1,\"b\":[1,3]}"));
		assertEquals("{\"b\":[1,3],\"parcial\":null}", second.toString());
		JsonObject third = new JsonObject();
		assertFalse(fields.add(third, json("{\"a\":1,\"b\":[1,3]}")));
	}

	@Test
	void regionGoesByHeightThenZThenX() {
		// 3 × 2 × 2: la casilla 6 es la primera de la segunda altura.
		JsonObject region = Diffs.region(new int[] {0, 10, 0}, new int[] {2, 11, 1}, i -> i < 6 ? "minecraft:stone" : "minecraft:air");
		assertEquals("{\"min\":[0,10,0],\"max\":[2,11,1],\"pal\":[\"minecraft:stone\",\"minecraft:air\"],\"rle\":[[0,6],[1,6]]}",
			region.toString());
	}

	@Test
	void constantsIncludePrivateOnes() {
		assertEquals(64, Diffs.constants(Walls.class).get("Walls.CAP").getAsInt());
	}

	@Test
	void tokensAreRemovedAtAnyDepth() {
		assertEquals("{\"a\":[{\"b\":1}]}", Diffs.withoutSecrets(json("{\"token\":\"x\",\"a\":[{\"b\":1,\"tokenFile\":\"y\"}]}")).toString());
	}
}
