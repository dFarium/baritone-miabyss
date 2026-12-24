package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OutboxTest {
	@TempDir
	Path directory;

	private static JsonObject message(String id) {
		JsonObject message = new JsonObject();
		message.addProperty("id", id);
		return message;
	}

	@Test
	void sobreviveAlCierreYConservaElOrden() throws IOException {
		Path file = directory.resolve("estado/pendientes.json");
		Outbox outbox = new Outbox(file);
		outbox.add(message("a"));
		outbox.add(message("b"));
		outbox.add(message("c"));
		outbox.remove("b");
		assertEquals(java.util.List.of(message("a"), message("c")), new Outbox(file).pending());
	}

	@Test
	void unArchivoIlegibleNoSeDescarta() throws IOException {
		Path file = directory.resolve("pendientes.json");
		Files.writeString(file, "{a medias");
		assertThrows(IOException.class, () -> new Outbox(file));
	}

	@Test
	void elOrquestadorSoloPuedeSerLocal() throws IOException {
		Outbox outbox = new Outbox(directory.resolve("p.json"));
		for (String server : new String[] {"example.org:5280", "localhost:5280", "127.0.0.1:1@example.org:5280", "127.0.0.1:1/x?"}) {
			assertThrows(IllegalArgumentException.class,
				() -> new Link(server, "t", "1", outbox, System::nanoTime, Link.Timing.DEFAULT, text -> {}), server);
		}
	}
}
