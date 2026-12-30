package dev.benchclient.sim.batch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import dev.benchclient.sim.batch.tool.Batch;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BatchTest {
	@TempDir Path directory;

	private static Sweep sweep(String json) {
		return Sweep.parse(JsonParser.parseString(json).getAsJsonObject());
	}

	private Map<String, Object> run(Simulation simulation, String json) throws Exception {
		return new Batch(simulation, sweep(json), directory, "prueba", p -> {}).run();
	}

	private long lines() throws IOException {
		long total = 0;
		try (Stream<Path> files = Files.list(directory)) {
			for (Path file : files.filter(f -> f.toString().endsWith(".jsonl.gz")).toList())
				try (InputStream in = new GZIPInputStream(Files.newInputStream(file))) {
					total += new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().count();
				}
		}
		return total;
	}

	@Test
	void gridAndRangeKeepTheBaseFirst() {
		Sweep s = sweep("{\"base\":{\"a\":1},\"parametros\":{\"a\":{\"desde\":1,\"hasta\":2,\"paso\":0.5},\"b\":{\"valores\":[true,\"x\"]}}}");
		assertEquals(Map.of("a", 1.0), s.variants().get(0));
		assertEquals(7, s.variants().size());
	}

	@Test
	@SuppressWarnings("unchecked")
	void dropsBadVariantsAndConfirmsTheBestOnOtherSeeds() throws Exception {
		Map<String, Object> summary = run(new FakeSimulation(), "{\"base\":{\"coste\":3,\"lado\":8},\"parametros\":{\"coste\":{\"valores\":[1,2,4,5,6,7]}},"
			+ "\"objetivo\":{\"metrica\":\"ticks\",\"sentido\":\"min\"},\"semillas\":{\"inicial\":4,\"maximo\":16,\"mejores\":2,\"confirmar\":8},\"hilos\":4}");
		List<Map<String, Object>> confirmed = (List<Map<String, Object>>) summary.get("confirmacion");
		assertEquals(Map.of("coste", 1.0, "lado", 8.0), confirmed.get(1).get("config"));
		assertEquals(8, confirmed.get(1).get("mapas"));
		assertEquals(-640.0, (double) ((Map<String, Object>) confirmed.get(1).get("contraReferencia")).get("diferencia"), 1e-9);
		assertEquals("completa", summary.get("parada"));
		assertTrue(Files.list(directory.resolve("trazas")).count() > 0);
	}

	@Test
	@SuppressWarnings("unchecked")
	void aFailingMapIsCountedAndDisqualifiesItsVariant() throws Exception {
		Simulation broken = (seed, config, trace) -> {
			if (seed == 1 && config.containsKey("romper")) throw new IllegalStateException("roto");
			return new FakeSimulation().run(seed, config, trace);
		};
		Map<String, Object> summary = run(broken, "{\"base\":{\"lado\":4},\"variantes\":[{\"romper\":true}],"
			+ "\"semillas\":{\"inicial\":4,\"maximo\":4,\"confirmar\":0},\"hilos\":2}");
		Map<String, Object> variant = ((List<Map<String, Object>>) summary.get("orden")).get(1);
		assertEquals(1, variant.get("fallos"));
		assertEquals(false, variant.get("cumple"));
		assertEquals(3, variant.get("mapas"));
		assertEquals(8, lines());
	}

	@Test
	void neverExceedsTheByteLimit() throws Exception {
		Map<String, Object> summary = run(new FakeSimulation(), "{\"base\":{\"lado\":16},\"semillas\":{\"inicial\":100000,\"maximo\":100000},"
			+ "\"limites\":{\"megas\":0.2,\"segundos\":60},\"hilos\":4}");
		long size;
		try (Stream<Path> files = Files.walk(directory)) {
			size = files.filter(f -> f.toString().endsWith(".gz")).mapToLong(f -> f.toFile().length()).sum();
		}
		assertTrue(size <= 0.2 * 1024 * 1024, "bytes " + size);
		assertEquals("tope de bytes", summary.get("parada"));
		assertTrue(lines() > 0);
	}
}
