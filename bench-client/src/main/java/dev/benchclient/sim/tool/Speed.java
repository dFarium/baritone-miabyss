package dev.benchclient.sim.tool;

import dev.benchclient.sim.BlockWorld;
import dev.benchclient.sim.Item;
import dev.benchclient.sim.Items;
import dev.benchclient.sim.Keys;
import dev.benchclient.sim.Player;

import java.util.List;
import java.util.Locale;

/** Cuántos ticks por segundo hace un hilo repitiendo las teclas grabadas. Es lo único que mira el reloj. */
final class Speed {
	private Speed() {}

	static String report(Movement movement) {
		List<Movement.State> states = movement.states;
		return String.format(Locale.ROOT, "\n### Velocidad (un hilo)\n\n| caso | ticks/s |\n|---|---|\n| solo jugador | %.0f |\n| jugador y 50 objetos | %.0f |\n",
			run(movement.world, states, 0), run(movement.world, states, 50));
	}

	private static double run(BlockWorld world, List<Movement.State> states, int drops) {
		double rate = 0;
		// Varias pasadas: la primera calienta la máquina de Java.
		for (int pass = 0; pass < 3; pass++) {
			Player player = new Player(world);
			Items items = new Items(world);
			long ticks = 0;
			long from = System.nanoTime();
			while (System.nanoTime() - from < 1_000_000_000L) {
				for (int i = 1; i < states.size(); i++, ticks++) {
					Movement.State now = states.get(i);
					if (now == null) continue;
					// Se vuelve al sitio grabado cada 100 ticks para que la carga sea la de la corrida, y los objetos se
					// sueltan de nuevo junto al jugador: si no, caducan y se acaba midiendo sin ellos.
					if (i % 100 == 1) {
						player.reset(now.pos()[0], now.pos()[1], now.pos()[2], 0, 0, 0, now.ground(), false, false);
						items.all().clear();
						for (int n = 0; n < drops; n++) {
							items.add(new Item(n, "piedra" + n, 1, 64, player.x, player.y + 1, player.z, 0.05, 0.2, 0.05, 10));
						}
					}
					player.tick(now.keys() == null ? Keys.NONE : now.keys(), now.yaw());
					if (drops > 0) items.tick(null);
				}
			}
			rate = ticks / ((System.nanoTime() - from) / 1e9);
		}
		return rate;
	}
}
