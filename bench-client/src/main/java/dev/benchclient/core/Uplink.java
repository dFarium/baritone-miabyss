package dev.benchclient.core;

import com.google.gson.JsonObject;

/** Todo lo que el controlador orquestado pide a su enlace: `Link` por red, o `LocalLink` en el simulador. */
public interface Uplink extends AssignedWork.Port, AutoCloseable {
	void start();

	/** El siguiente suceso recibido, o null. */
	Link.Event poll();

	/** Cómo está el jugador, para el próximo latido. */
	void status(JsonObject value);

	@Override
	void close();
}
