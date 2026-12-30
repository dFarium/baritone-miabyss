package dev.benchclient;

import dev.benchclient.core.Params;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Objetos del suelo vistos alguna vez: fuera de la vista el juego no los conserva, y al volver a entrar su edad en
 * el cliente empieza de cero. Solo maneja ids y coordenadas.
 */
final class ItemMemory {
	ItemMemory() {
		this(Params.DEFAULT);
	}

	ItemMemory(Params params) {
		GIVE_UP_TICKS = params.integer("ItemMemory.GIVE_UP_TICKS");
		REACH = params.real("ItemMemory.REACH");
		STUCK_TICKS = params.integer("ItemMemory.STUCK_TICKS");
		PROGRESS = params.real("ItemMemory.PROGRESS");
	}

	/** Ticks persiguiéndolo a menos de `REACH` bloques antes de abandonarlo. */
	private final int GIVE_UP_TICKS;
	private final double REACH;
	/** Ticks de un viaje sin acercarse antes de abandonarlo. */
	private final int STUCK_TICKS;
	private final double PROGRESS;

	static final class Item {
		final int id;
		final int firstSeen;
		double x;
		double y;
		double z;
		boolean grounded;
		/** Ticks en que se desvió hacia él mientras rompía: no cuenta para abandonarlo en el repaso. */
		int collected;
		boolean abandoned;
		/** Ya se anotó en el registro que el cliente lo ve dentro de la pared. */
		boolean reported;
		private boolean retried;
		private int near;
		/** Último tick en que se fue a por él, mejor distancia del viaje y cuándo se logró. */
		private int fetched = -1;
		private double best;
		private int improved;

		private Item(int id, int tick) {
			this.id = id;
			firstSeen = tick;
		}
	}

	private final Map<Integer, Item> items = new LinkedHashMap<>();

	void see(int id, double x, double y, double z, boolean grounded, int tick) {
		Item item = items.computeIfAbsent(id, key -> new Item(key, tick));
		item.x = x;
		item.y = y;
		item.z = z;
		item.grounded = grounded;
	}

	List<Item> all() {
		return new ArrayList<>(items.values());
	}

	void forget(int id) {
		items.remove(id);
	}

	/** Anota un tick yendo a por el objeto. Devuelve por qué se abandona, o null si se sigue. */
	String fetching(Item item, double distance, int tick) {
		if (item.fetched != tick - 1 || distance < item.best - PROGRESS) {
			item.best = distance;
			item.improved = tick;
		}
		item.fetched = tick;
		if (distance < REACH) item.near++;
		String reason = item.near >= GIVE_UP_TICKS ? "no se deja recoger"
			: distance >= REACH && tick - item.improved >= STUCK_TICKS ? "sin acercarse" : null;
		if (reason != null) item.abandoned = true;
		return reason;
	}

	/** Da otra oportunidad, una sola por pasada, a lo abandonado. Devuelve true si había algo. */
	boolean retry() {
		boolean any = false;
		for (Item item : items.values()) {
			if (!item.abandoned || item.retried) continue;
			item.abandoned = false;
			item.retried = true;
			item.near = 0;
			item.fetched = -1;
			any = true;
		}
		return any;
	}

	/** Al bajar de pasada el suelo cambia: todo vuelve a ser candidato. */
	void newPass() {
		for (Item item : items.values()) {
			item.abandoned = false;
			item.retried = false;
			item.near = 0;
			item.collected = 0;
			item.fetched = -1;
		}
	}
}
