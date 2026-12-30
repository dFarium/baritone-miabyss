package dev.benchclient;

import dev.benchclient.simgame.container.ContainerClient;
import dev.benchclient.simgame.container.ContainerServer;
import dev.benchclient.simgame.container.Items;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * Los contenedores de un mundo simulado, que comparten todos sus workers. Cada `SimGame` ocupa un `Seat`: el inventario
 * del cliente solo cambia por la predicción de sus clics o por lo que manda el servidor.
 */
final class SimStorage {
	final ContainerServer server = new ContainerServer();
	private final Map<String, Seat> seats = new LinkedHashMap<>();
	/** Jugadores quietos que no simula nadie, para ocupar un sitio. */
	final List<Game.Other> bystanders = new ArrayList<>();
	private long ticked = -1;

	SimStorage() {
		server.onDrop((name, item) -> seats.get(name).game.throwItem(item));
	}

	Seat join(SimGame game, Inventory client, int upTicks, int downTicks) {
		String name = "sim" + (seats.size() + 1);
		Seat seat = new Seat(game, server.join(name, upTicks, downTicks), client);
		seats.put(name, seat);
		return seat;
	}

	/** Ya no está junto a los cofres. */
	void leave(SimGame game) {
		seats.values().forEach(seat -> seat.gone |= seat.game == game);
	}

	final class Seat {
		private boolean gone;
		private final SimGame game;
		private final ContainerServer.User user;
		private final Inventory inventory;
		final ContainerClient client;
		private boolean loaded;

		private Seat(SimGame game, ContainerServer.User user, Inventory inventory) {
			this.game = game;
			this.user = user;
			this.inventory = inventory;
			client = new ContainerClient(user, inventory);
		}

		SimStorage storage() {
			return SimStorage.this;
		}

		/** Antes del controlador. La primera vez, el servidor parte de lo que lleva el cliente. */
		void begin(long tick) {
			if (!loaded) user.load(inventory);
			loaded = true;
			client.tick(tick);
		}

		/** Varios workers lo piden en el mismo tick: el servidor solo avanza una vez. */
		void serverTick(long tick) {
			if (tick <= ticked) return;
			ticked = tick;
			server.tick(tick);
		}

		/** El inventario que vale: el del servidor. */
		Inventory held() {
			return user.inventory();
		}

		/** Recoge lo que quepa de ese montón y devuelve cuánto. */
		int pickUp(String kind, int count) {
			return server.pickUp(user, Items.stack(kind, count));
		}

		void resend(int slot) {
			user.resend(slot);
		}

		/** Dónde están los demás, para hacer cola. */
		List<Game.Other> others() {
			List<Game.Other> found = new ArrayList<>(bystanders);
			for (Seat other : seats.values()) {
				if (other != this && !other.gone) found.add(new Game.Other(other.game.position(), false));
			}
			return found;
		}

		boolean use(BlockPos pos) {
			if (!server.container(pos)) return false;
			client.use(pos);
			return true;
		}
	}
}
