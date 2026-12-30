package dev.benchclient.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.regex.Pattern;

/** El contenido de `config/worker.json`. Los errores nunca repiten lo leído: ahí va el token. */
public record WorkerFile(String orchestrator, String token, boolean record, boolean ownRoutes) {
	private static final Pattern ADDRESS = Pattern.compile("127\\.0\\.0\\.1:\\d{1,5}");
	/** Sin espacios ni controles: va en una cabecera HTTP, y un valor raro saldría en el mensaje de la excepción. */
	private static final Pattern TOKEN = Pattern.compile("[\\x21-\\x7e]{1,512}");

	public static WorkerFile parse(String text) {
		JsonObject json;
		try {
			// El Bloc de notas puede poner una marca al principio.
			json = JsonParser.parseString(text.startsWith("\uFEFF") ? text.substring(1) : text).getAsJsonObject();
		} catch (RuntimeException error) {
			throw new IllegalArgumentException("no es un objeto JSON");
		}
		String address = string(json, "orchestrator");
		if (!ADDRESS.matcher(address).matches()) throw new IllegalArgumentException("«orchestrator» debe ser 127.0.0.1:puerto");
		String token = string(json, "token");
		if (!TOKEN.matcher(token).matches()) throw new IllegalArgumentException("«token» no es válido");
		// Opcional y apagada: grabar el juego normal escribe mucho a disco.
		JsonElement record = json.get("grabar");
		// Opcional: quién hace los caminos largos; sin indicarlo, Baritone.
		String routes = json.has("rutas") ? string(json, "rutas") : "baritone";
		if (!routes.equals("baritone") && !routes.equals("propias")) throw new IllegalArgumentException("«rutas» debe ser baritone o propias");
		return new WorkerFile(address, token, record != null && record.isJsonPrimitive() && record.getAsBoolean(), routes.equals("propias"));
	}

	private static String string(JsonObject json, String name) {
		JsonElement value = json.get(name);
		if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
			throw new IllegalArgumentException("falta «" + name + "»");
		}
		return value.getAsString();
	}

	@Override
	public String toString() {
		return "WorkerFile[" + orchestrator + "]";
	}
}
