package dev.benchclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.core.ChestChoice.Category;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Worker;
import dev.benchclient.simgame.VanillaData;
import dev.benchclient.simgame.container.Items;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** El `DepositTask` de verdad contra los contenedores del simulador, en un suelo llano. */
class DepositScenarioTest {
	@BeforeAll
	static void start() {
		VanillaData.start();
	}

	private static SimWorld floor() {
		SimWorld world = new SimWorld(0, 0, 0, 15, 5, 11);
		for (int x = 0; x <= 15; x++) for (int z = 0; z <= 11; z++) world.set(new BlockPos(x, 0, z), Blocks.STONE.defaultBlockState());
		for (int x : new int[] {2, 3}) world.set(new BlockPos(x, 1, 1), Blocks.CHEST.defaultBlockState());
		// La lava, a ras de suelo.
		world.set(new BlockPos(10, 0, 2), Blocks.LAVA.defaultBlockState());
		return world;
	}

	private static SimGame game(double x, double z) {
		SimGame game = new SimGame(floor(), floor(), 5, pos -> List.of(), 1);
		game.place(x, 1, z, 0, 0, 0, true, 180, 20, 0, 0);
		game.route(new SimStraightRoute(game));
		return game;
	}

	private static DepositTask.Depot depot(int x, Category category) {
		return new DepositTask.Depot(new BlockPos(x, 1, 1), x + 0.5, 1, 2.5, category);
	}

	private static final DepositTask.Depot LAVA = new DepositTask.Depot(new BlockPos(10, 0, 2), 10.5, 1, 4.5, Category.LAVA);

	/** Un worker corriendo su depósito. */
	private static final class Running {
		final SimGame game;
		final DepositTask task;
		final Worker worker = new Worker();
		final Map<String, Integer> states = new TreeMap<>();

		Running(SimGame game, DepositTask task) {
			this.game = game;
			this.task = task;
			worker.add(task);
		}

		void tick(long now) {
			game.begin(now);
			Trace.begin();
			worker.observe();
			worker.tick();
			Trace.finish(false);
			states.merge(Trace.current().text(), 1, Integer::sum);
			game.end();
		}
	}

	private static long run(long from, int ticks, Running... running) {
		Trace.enable(true);
		try {
			for (long now = from; now < from + ticks; now++) for (Running each : running) each.tick(now);
		} finally {
			Trace.enable(false);
		}
		return from + ticks;
	}

	private static int count(Container container, String item) {
		int total = 0;
		for (int i = 0; i < container.getContainerSize(); i++) {
			ItemStack stack = container.getItem(i);
			if (stack.typeHolder().getRegisteredName().equals(item)) total += stack.getCount();
		}
		return total;
	}

	private static void stone(SimGame game, int stacks) {
		for (int i = 0; i < stacks; i++) game.inventory().setItem(9 + i, Items.stack("minecraft:stone", 64));
	}

	private static List<ItemStack> content(ItemStack pack) {
		return pack.get(DataComponents.CONTAINER).nonEmptyItemCopyStream().toList();
	}

	@Test
	void guardaEnLasMochilasSinMoverse() {
		SimGame game = game(7.5, 7.5);
		var chest = game.storage().server.chest(new BlockPos(2, 1, 1), 54);
		stone(game, 10);
		game.inventory().setItem(27, Items.pack("W-1"));
		game.inventory().setItem(28, Items.pack("W-2"));
		var task = new DepositTask(game, null, List.of(depot(2, Category.STONE)));
		task.request("sector");
		var running = new Running(game, task);
		run(0, 300, running);
		assertNull(task.pending());
		// Todo menos la reserva de 64.
		assertEquals(9, content(game.inventory().getItem(27)).size());
		assertEquals(0, count(chest, "minecraft:stone"));
		assertEquals(7.5, game.position().x);
		assertFalse(running.states.containsKey("mueve-deposito"));
	}

	@Test
	void conLosCofresLlenosEsperaYSigueCuandoHaySitio() {
		SimGame game = game(2.5, 2.5);
		var chest = game.storage().server.chest(new BlockPos(2, 1, 1), 54);
		for (int i = 0; i < 54; i++) chest.setItem(i, Items.stack("minecraft:dirt", 64));
		stone(game, 3);
		var task = new DepositTask(game, null, List.of(depot(2, Category.STONE)));
		task.request("sector");
		var running = new Running(game, task);
		long now = run(0, 100, running);
		assertTrue(task.waiting());
		assertTrue(task.storageFull());
		assertEquals(Worker.State.WAITING_FOR_OPERATOR, task.state());
		chest.setItem(0, ItemStack.EMPTY);
		chest.setItem(1, ItemStack.EMPTY);
		run(now, 400, running);
		assertNull(task.pending());
		assertEquals(128, count(chest, "minecraft:stone"));
	}

	@Test
	void cambiaElPicoGastadoPorElRecambio() {
		SimGame game = game(3.5, 2.5);
		ItemStack worn = Items.stack("minecraft:diamond_pickaxe", 1);
		worn.setDamageValue(worn.getMaxDamage() * 95 / 100);
		game.inventory().setItem(0, worn);
		var chest = game.storage().server.chest(new BlockPos(3, 1, 1), 27);
		chest.setItem(4, Items.stack("minecraft:diamond_pickaxe", 1));
		var task = new DepositTask(game, null, List.of());
		task.tools(List.of(depot(3, Category.STONE)));
		var running = new Running(game, task);
		run(0, 200, running);
		assertNull(task.pending());
		assertEquals(0, game.inventory().getItem(0).getDamageValue());
		assertTrue(chest.getItem(4).getDamageValue() > 0);
	}

	@Test
	void conLaLavaOcupadaHaceColaYDespuesTiraLoQueSobra() {
		SimGame game = game(10.5, 6.5);
		stone(game, 5);
		game.storage().server.chest(new BlockPos(2, 1, 1), 54);
		game.storage().bystanders.add(new Game.Other(new net.minecraft.world.phys.Vec3(10.5, 1, 4.5), false));
		var task = new DepositTask(game, null, List.of(depot(2, Category.STONE), LAVA), kind -> true);
		task.request("sector");
		var running = new Running(game, task);
		long now = run(0, 60, running);
		assertTrue(running.states.get("depo-cola") >= 50);
		assertEquals(0, game.counts.getOrDefault("tirados", 0));
		game.storage().bystanders.clear();
		run(now, 300, running);
		assertNull(task.pending());
		assertEquals(256, game.counts.get("tirados"));
		assertTrue(running.states.containsKey("depo-lava"));
	}

	@Test
	void dosWorkersEnElMismoCofreNoPierdenNiDuplican() {
		SimGame a = game(2.5, 2.5), b = game(2.5, 4.5);
		b.share(a.storage());
		var chest = a.storage().server.chest(new BlockPos(2, 1, 1), 54);
		stone(a, 6);
		stone(b, 6);
		var first = new DepositTask(a, null, List.of(depot(2, Category.STONE)));
		var second = new DepositTask(b, null, List.of(depot(2, Category.STONE)));
		first.request("sector");
		second.request("sector");
		var one = new Running(a, first);
		var two = new Running(b, second);
		run(0, 600, one, two);
		assertNull(first.pending());
		assertNull(second.pending());
		// Cada uno se queda con su reserva de 64.
		assertEquals(2 * 5 * 64, count(chest, "minecraft:stone"));
		assertEquals(64, a.inventory().getNonEquipmentItems().stream().mapToInt(ItemStack::getCount).sum());
		assertEquals(64, b.inventory().getNonEquipmentItems().stream().mapToInt(ItemStack::getCount).sum());
	}
}
