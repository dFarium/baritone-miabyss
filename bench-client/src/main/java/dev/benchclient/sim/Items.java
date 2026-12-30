package dev.benchclient.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/** Los objetos de un mundo: caída, fusión y recogida. */
public final class Items {
	private final BlockWorld world;
	private final List<Item> items = new ArrayList<>();

	public Items(BlockWorld world) {
		this.world = world;
	}

	public void add(Item item) {
		items.add(item);
	}

	public void remove(int id) {
		items.removeIf(item -> item.id == id);
	}

	public List<Item> all() {
		return items;
	}

	/** `merged` recibe el que desaparece y el que se queda con lo suyo. */
	public void tick(BiConsumer<Item, Item> merged) {
		for (int i = 0; i < items.size(); i++) {
			Item item = items.get(i);
			if (item.count > 0 && item.tick(world)) merge(item, merged);
		}
		items.removeIf(item -> item.count <= 0 || item.age >= 6000);
	}

	private void merge(Item item, BiConsumer<Item, Item> merged) {
		Box reach = item.box().inflate(0.5, 0, 0.5);
		for (Item other : items) {
			if (other == item || other.count <= 0 || other.count >= other.max || !other.kind.equals(item.kind)
				|| other.count + item.count > item.max || !other.box().intersects(reach)) continue;
			// Se vacía el que menos lleva.
			Item to = other.count < item.count ? item : other;
			Item from = to == item ? other : item;
			to.count += from.count;
			to.delay = Math.max(to.delay, from.delay);
			to.age = Math.min(to.age, from.age);
			from.count = 0;
			if (merged != null) merged.accept(from, to);
			if (item.count <= 0) return;
		}
	}

	/** Alcanza a recogerlo: la caja del jugador, ensanchada 1 en horizontal y 0,5 en vertical, toca la del objeto. */
	public static boolean reaches(Box player, Item item) {
		return item.delay == 0 && player.inflate(1, 0.5, 1).intersects(item.box());
	}
}
