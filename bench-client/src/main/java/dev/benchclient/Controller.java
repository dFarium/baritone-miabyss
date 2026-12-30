package dev.benchclient;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;

/** Una forma de minar. Todos los métodos se llaman desde el hilo del juego. */
interface Controller {
	void start(Minecraft mc);

	/** Se llama al principio de cada tick de la ventana medida. */
	void tick(Minecraft mc);

	/** Qué intentaba hacer en este tick; el runner le suma si llegó a romper. */
	String activity(Minecraft mc);

	/** Verdadero cuando ya no queda nada por hacer: la ventana se cierra antes de tiempo. */
	default boolean finished() {
		return false;
	}

	/** Objetos que dejó de intentar recoger. */
	default int abandoned() {
		return 0;
	}

	void stop(Minecraft mc);

	/** Añade al tick registrado lo propio del controlador. */
	default void annotate(JsonObject tick) {}

	/** Para la traza: se podría picar ya algo del sector asignado, o null si no viene al caso o no se sabe. Solo lee. */
	/** La tarea con el control, para la grabación; null sin ninguna. */
	default String task() {
		return null;
	}

	default Boolean reach(Minecraft mc) {
		return null;
	}

	/** Estado del worker, o null si el controlador no lo usa. */
	default String state() {
		return null;
	}
}
