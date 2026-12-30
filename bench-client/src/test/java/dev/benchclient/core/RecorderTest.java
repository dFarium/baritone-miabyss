package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecorderTest {
	@TempDir
	Path folder;

	@Test
	void loQueSeDesgastaLlevaDurabilidadAunqueEsteIntacto() {
		assertEquals(2031, Lines.durability(2031, 0));
		assertEquals(2000, Lines.durability(2031, 31));
		// Sin máximo no se desgasta: el campo se omite.
		assertEquals(null, Lines.durability(0, 0));
	}

	private static List<JsonObject> read(Path file) throws IOException {
		return Files.readAllLines(file).stream().map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
	}

	@Test
	void writesInOrderAndKeepsTheTick() throws IOException {
		Path file = folder.resolve("grabacion-W1.jsonl");
		try (Recorder recorder = new Recorder(file, 100, text -> {})) {
			recorder.add(recorder.line("cab"));
			recorder.tick(7);
			recorder.add(recorder.line("t"));
		}
		assertEquals(List.of("{\"k\":\"cab\",\"t\":0}", "{\"k\":\"t\",\"t\":7}"), Files.readAllLines(file));
	}

	@Test
	void countsWhatDoesNotFit() throws IOException {
		Path file = folder.resolve("llena.jsonl");
		int total = 20_000;
		try (Recorder recorder = new Recorder(file, 4, text -> {})) {
			for (int i = 0; i < total; i++) recorder.add(recorder.line("b"));
		}
		List<JsonObject> lines = read(file);
		long written = lines.stream().filter(line -> line.get("k").getAsString().equals("b")).count();
		long lost = lines.stream().filter(line -> line.get("k").getAsString().equals("perdidos")).mapToLong(line -> line.get("n").getAsLong()).sum();
		assertEquals(total, written + lost);
	}

	/** Una línea de cada `k`, para ver la forma que tienen; queda en `build/grabacion-ejemplo.jsonl`. */
	@Test
	void oneLineOfEachKind() throws IOException {
		Path file = Path.of("build/grabacion-ejemplo.jsonl");
		try (Recorder recorder = new Recorder(file, 100, text -> {})) {
			JsonObject header = recorder.line("cab");
			header.addProperty("v", 1);
			header.add("config", Diffs.withoutSecrets(JsonParser.parseString("{\"server\":\"127.0.0.1:1\",\"tokenFile\":\"x\"}")));
			header.add("constantes", Diffs.constants(Walls.class));
			recorder.add(header);
			recorder.tick(1);
			JsonObject tick = recorder.line("t");
			tick.addProperty("ms", 1_767_000_000_000L);
			tick.addProperty("gt", 4200);
			JsonObject now = new JsonObject();
			now.add("pos", Diffs.point(451.2, 38, 7.9));
			now.addProperty("mano", 0);
			new Diffs.Fields().add(tick, now);
			tick.addProperty("g", 180);
			recorder.add(tick);
			JsonObject region = recorder.line("region");
			Diffs.region(new int[] {0, 0, 0}, new int[] {1, 1, 1}, i -> i < 3 ? "minecraft:stone" : "minecraft:air")
				.entrySet().forEach(entry -> region.add(entry.getKey(), entry.getValue()));
			recorder.add(region);
			recorder.add(Lines.block(recorder.line("b"), 1, 2, 3, "minecraft:stone", "minecraft:air", "prediccion"));
			recorder.add(Lines.entity(recorder.line("e+"), 33, Diffs.point(1.5, 2, 3.5), Diffs.point(0, -0.04, 0), false, 1));
			recorder.add(Lines.entity(recorder.line("e"), 33, Diffs.point(1.5, 1, 3.5), Diffs.point(0, 0, 0), true, 2));
			recorder.add(Lines.gone(recorder.line("e-"), 33, 7, 7));
			JsonObject slot = recorder.line("inv");
			slot.addProperty("casilla", 0);
			recorder.add(Lines.item(slot, "minecraft:netherite_pickaxe", 1, 2000, Map.of("minecraft:fortune", 3)));
			JsonObject window = recorder.line("cont");
			window.addProperty("ev", "abre");
			window.addProperty("ventana", 2);
			recorder.add(window);
			recorder.add(Lines.action(recorder.line("a"), "start_destroy_block", new int[] {1, 2, 3}, "up", null, 12));
			recorder.add(Lines.click(recorder.line("a"), 2, 14, 0, "PICKUP"));
			JsonObject ack = recorder.line("ack");
			ack.addProperty("seq", 12);
			recorder.add(ack);
			Decisions.enable(recorder::add);
			Decisions.tick(1);
			ChestChoice chests = new ChestChoice(List.of(ChestChoice.Category.STONE, ChestChoice.Category.LAVA));
			chests.next(java.util.Set.of(Deposit.Kind.STONE));
			Decisions.disable();
			JsonObject nav = recorder.line("nav");
			nav.addProperty("ev", "destino");
			nav.add("a", Diffs.point(10, 38, 20));
			recorder.add(nav);
			recorder.add(Lines.message(recorder.line("msg"), true,
				JsonParser.parseString("{\"type\":\"Heartbeat\",\"body\":{\"token\":\"secreto\"}}").getAsJsonObject()));
			recorder.add(Lines.warning(recorder.line("aviso"), "WARN", "bench-client", "Sin camino", null));
		}
		List<String> lines = Files.readAllLines(file);
		assertTrue(lines.stream().noneMatch(line -> line.contains("secreto") || line.contains("tokenFile")));
		List<String> kinds = new ArrayList<>(read(file).stream().map(line -> line.get("k").getAsString()).distinct().toList());
		assertEquals(List.of("cab", "t", "region", "b", "e+", "e", "e-", "inv", "cont", "a", "ack", "d", "df", "nav", "msg", "aviso"), kinds);
	}
}
