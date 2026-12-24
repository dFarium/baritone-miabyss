package dev.benchclient.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Mensajes sin confirmar, en orden y en disco: sobreviven al cierre del juego. Cada uno conserva su id en los
 * reintentos. Los latidos no pasan por aquí.
 */
public final class Outbox {
	private final Path file;
	private final List<JsonObject> messages = new ArrayList<>();
	/** La última escritura falló: hay que repetirla. */
	private boolean dirty;

	public Outbox(Path file) throws IOException {
		this.file = file;
		Files.createDirectories(file.toAbsolutePath().getParent());
		if (!Files.exists(file)) return;
		// Un archivo ilegible no se descarta: podría llevar un trabajo terminado sin entregar.
		try {
			for (JsonElement message : JsonParser.parseString(Files.readString(file)).getAsJsonArray()) {
				messages.add(message.getAsJsonObject());
			}
		} catch (RuntimeException error) {
			throw new IOException("Pendientes ilegibles en " + file, error);
		}
	}

	public synchronized void add(JsonObject message) {
		messages.add(message);
		dirty = true;
		flush();
	}

	public synchronized void remove(String id) {
		if (!messages.removeIf(message -> message.get("id").getAsString().equals(id))) return;
		dirty = true;
		flush();
	}

	/** Del más viejo al más nuevo. */
	public synchronized List<JsonObject> pending() {
		return List.copyOf(messages);
	}

	/** Escribe lo que falte. Se escribe aparte y se renombra: un corte a medias deja el anterior entero. */
	public synchronized void flush() {
		if (!dirty) return;
		JsonArray array = new JsonArray();
		messages.forEach(array::add);
		try {
			Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temporary, array.toString());
			Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			dirty = false;
		} catch (IOException error) {
			// En Windows el archivo puede estar tomado un instante; se reintenta.
		}
	}
}
