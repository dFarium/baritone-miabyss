package dev.benchclient.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;

/** La forma de cada línea de la grabación que no es una decisión. Rellenan la que da `Recorder.line`. */
public final class Lines {
	private Lines() {}

	public static JsonObject block(JsonObject line, int x, int y, int z, String before, String after, String why) {
		line.add("p", Diffs.array(x, y, z));
		line.addProperty("de", before);
		line.addProperty("a", after);
		line.addProperty("por", why);
		return line;
	}

	/** Las zonas de un grupo en las que se miran bloques desde ahora; vacía si ninguna. */
	public static JsonObject zones(JsonObject line, String group, java.util.List<int[]> boxes) {
		line.addProperty("grupo", group);
		JsonArray list = new JsonArray();
		boxes.forEach(box -> list.add(Diffs.array(box)));
		line.add("cajas", list);
		return line;
	}

	/** Posición y velocidad de una entidad; `count` solo en objetos. */
	public static JsonObject entity(JsonObject line, int id, JsonArray pos, JsonArray vel, boolean ground, Integer count) {
		line.addProperty("id", id);
		line.add("pos", pos);
		line.add("vel", vel);
		line.addProperty("suelo", ground);
		if (count != null) line.addProperty("n", count);
		return line;
	}

	/** `taker`: quién la recogió, si el servidor lo dijo; `self`: el id del propio jugador. */
	public static JsonObject gone(JsonObject line, int id, Integer taker, int self) {
		line.addProperty("id", id);
		if (taker == null) return line;
		line.addProperty("recogio", taker);
		line.addProperty("propio", taker == self);
		return line;
	}

	/**
	 * Lo que le queda a un objeto que se desgasta, o null si no es de esos. Cuenta aunque esté intacto o sea irrompible,
	 * como los picos del banco: el servidor lo apunta igual y las dos grabaciones tienen que coincidir.
	 */
	public static Integer durability(int maxDamage, int damage) {
		return maxDamage > 0 ? maxDamage - damage : null;
	}

	/** Un montón; vacío si `item` es null. */
	public static JsonObject item(JsonObject into, String item, int count, Integer durability, Map<String, Integer> enchantments) {
		if (item == null) {
			into.add("objeto", JsonNull.INSTANCE);
			return into;
		}
		into.addProperty("objeto", item);
		into.addProperty("n", count);
		if (durability != null) into.addProperty("durabilidad", durability);
		if (enchantments.isEmpty()) return into;
		JsonObject list = new JsonObject();
		enchantments.forEach(list::addProperty);
		into.add("encantamientos", list);
		return into;
	}

	/** Una acción enviada; lo que no tenga, null. */
	public static JsonObject action(JsonObject line, String action, int[] position, String face, String hand, Integer sequence) {
		line.addProperty("accion", action);
		if (position != null) line.add("p", Diffs.array(position));
		if (face != null) line.addProperty("cara", face);
		if (hand != null) line.addProperty("mano", hand);
		// Lo que sale con 0 (soltar, cancelar) no lleva secuencia: el servidor no lo confirma.
		if (sequence != null && sequence > 0) line.addProperty("seq", sequence);
		return line;
	}

	public static JsonObject click(JsonObject line, int window, int slot, int button, String mode) {
		line.addProperty("accion", "clic");
		line.addProperty("ventana", window);
		line.addProperty("casilla", slot);
		line.addProperty("boton", button);
		line.addProperty("modo", mode);
		return line;
	}

	/** Un mensaje con el orquestador, sin ningún campo «token». */
	public static JsonObject message(JsonObject line, boolean out, JsonObject message) {
		line.addProperty("dir", out ? "sale" : "entra");
		JsonElement type = message.get("type");
		if (type != null) line.add("tipo", type);
		line.add("cuerpo", Diffs.withoutSecrets(message));
		return line;
	}

	public static JsonObject warning(JsonObject line, String level, String from, String text, Throwable error) {
		line.addProperty("nivel", level);
		line.addProperty("de", from);
		line.addProperty("texto", text);
		if (error != null) {
			StringWriter trace = new StringWriter();
			error.printStackTrace(new PrintWriter(trace));
			line.addProperty("traza", trace.toString());
		}
		return line;
	}
}
