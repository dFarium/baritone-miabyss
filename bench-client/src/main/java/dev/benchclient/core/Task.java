package dev.benchclient.core;

/** Una actividad del worker. Solo la que elige `Worker` mueve al jugador. */
public interface Task {
	/** Orden de la especificación §17: la primera manda. Solo se crean las tareas que existen. */
	enum Priority { EMERGENCY, HEALTH, DROPPED_ORE, REPAIR, ORE, INVENTORY, POTIONS, MINING }

	Priority priority();

	/** Tiene algo que hacer. */
	boolean wants();

	/** Puede soltar el control ahora sin dejar nada a medias. */
	boolean canYield();

	/** Estado del worker mientras esta tarea tiene el control. */
	Worker.State state();

	void tick();

	/** Cada tick, tenga o no el control. No puede mover al jugador. */
	default void observe() {}

	default void take() {}

	default void release() {}

	/** Tras `release`, cuando ya no mueve al jugador: hasta entonces ninguna otra toma el control. */
	default boolean released() {
		return true;
	}

	/** Terminada para siempre: el worker la descarta. */
	default boolean done() {
		return false;
	}
}
