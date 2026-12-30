package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Deja en `build/comprobacion/` una corrida mínima para pasarle a mano `npm run comprueba-grabacion` desde `bench/`: las
 * líneas del worker salen del grabador y del helper de decisiones; las del servidor y del reparto, de aquí.
 */
class RecordingCheckTest {
	private static final long MS = 1_767_000_000_000L;

	@Test
	void writesASmallRun() throws IOException {
		Path folder = Files.createDirectories(Path.of("build/comprobacion"));
		try (Recorder recorder = new Recorder(folder.resolve("grabacion-W1.jsonl"), 1000, text -> {})) {
			JsonObject header = recorder.line("cab");
			header.addProperty("v", 1);
			recorder.add(header);
			recorder.add(Lines.zones(recorder.line("zonas"), "sector", List.of(new int[] {0, 0, 0, 1, 0, 0})));
			Decisions.enable(recorder::add);
			for (int t = 0; t < 60; t++) {
				recorder.tick(t);
				Decisions.tick(t);
				if (t == 0) {
					JsonObject region = recorder.line("region");
					Diffs.region(new int[] {0, 0, 0}, new int[] {1, 0, 0}, i -> "minecraft:stone").entrySet()
						.forEach(entry -> region.add(entry.getKey(), entry.getValue()));
					recorder.add(region);
					JsonObject slot = recorder.line("inv");
					slot.addProperty("casilla", 0);
					recorder.add(Lines.item(slot, "minecraft:netherite_pickaxe", 1, 2000, Map.of()));
					new ChestChoice(List.of(ChestChoice.Category.STONE, ChestChoice.Category.LAVA)).next(Set.of(Deposit.Kind.STONE));
				}
				if (t == 1) {
					recorder.add(Lines.action(recorder.line("a"), "start_destroy_block", new int[] {0, 0, 0}, "up", null, 1));
					recorder.add(Lines.block(recorder.line("b"), 0, 0, 0, "minecraft:stone", "minecraft:air", "prediccion"));
				}
				if (t == 2) {
					JsonObject ack = recorder.line("ack");
					ack.addProperty("seq", 1);
					recorder.add(ack);
				}
				JsonObject tick = recorder.line("t");
				tick.addProperty("ms", MS + t * 50);
				tick.addProperty("gt", 100 + t);
				recorder.add(tick);
			}
			Decisions.disable();
		}
		StringBuilder server = new StringBuilder("{\"k\":\"cab\",\"t\":0,\"v\":1}\n");
		server.append("{\"k\":\"region\",\"t\":0,\"min\":[0,0,0],\"max\":[1,0,0],\"pal\":[\"minecraft:stone\"],\"rle\":[[0,2]]}\n");
		for (int t = 0; t < 60; t++) {
			if (t == 1) server.append("{\"k\":\"b\",\"t\":1,\"p\":[0,0,0],\"a\":\"minecraft:air\"}\n");
			server.append("{\"k\":\"tick\",\"t\":" + t + ",\"ms\":" + (MS + t * 50) + ",\"gt\":" + (100 + t) + "}\n");
		}
		server.append("{\"k\":\"inv\",\"t\":59,\"jug\":\"W1\",\"fase\":\"fin\",\"items\":[{\"casilla\":0,\"objeto\":\"minecraft:netherite_pickaxe\",\"n\":1,\"durabilidad\":2000}]}\n");
		server.append("{\"k\":\"region\",\"t\":59,\"fase\":\"fin\",\"min\":[0,0,0],\"max\":[1,0,0],\"pal\":[\"minecraft:air\",\"minecraft:stone\"],\"rle\":[[0,1],[1,1]]}\n");
		Files.writeString(folder.resolve("grabacion-servidor.jsonl"), server);
		Files.writeString(folder.resolve("reparto.jsonl"), "{\"k\":\"reparto\",\"t\":0,\"ms\":" + MS + ",\"decisiones\":[]}\n");
		Files.writeString(folder.resolve("client-ticks-W1.jsonl"), "{}\n");
		assertTrue(Files.size(folder.resolve("grabacion-W1.jsonl")) > 0);
	}
}
