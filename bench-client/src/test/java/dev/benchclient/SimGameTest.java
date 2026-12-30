package dev.benchclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import dev.benchclient.core.Params;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Worker;
import dev.benchclient.simgame.VanillaData;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** El código de carriles, entero, sobre el juego simulado: un sector pequeño de piedra. */
class SimGameTest {
	@BeforeAll
	static void start() {
		VanillaData.start();
	}

	private static SimWorld world() {
		SimWorld world = new SimWorld(-8, -4, -8, 15, 12, 15);
		for (int x = -8; x <= 15; x++) {
			for (int z = -8; z <= 15; z++) {
				for (int y = -4; y <= 4; y++) world.set(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
			}
		}
		return world;
	}

	/** Lo que hizo en cada tick. */
	private static List<String> run(Params params) {
		SimWorld client = world(), server = world();
		SimGame game = new SimGame(client, server, 5, pos -> List.of(), 7);
		game.params(params);
		ItemStack pickaxe = new ItemStack(Items.NETHERITE_PICKAXE);
		pickaxe.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
		game.inventory().setItem(0, pickaxe);
		game.place(1.5, 5, 1.5, 0, 0, 0, true, 0, 20, 2, 0);
		boolean[] done = {false};
		Area area = new Area(0, 2, 0, 7, 4, 7);
		Worker worker = new Worker();
		worker.add(SectorSim.sector(game, client, area, area, List.of(), 20, false, true, done));
		List<String> trail = new ArrayList<>();
		Trace.enable(true);
		try {
			for (int tick = 0; tick < 5000 && !done[0]; tick++) {
				game.begin(tick);
				Trace.begin();
				worker.observe();
				worker.tick();
				Trace.finish(game.options().keyUp().isDown());
				String state = Trace.current().text();
				game.end();
				trail.add(state + " " + game.engine().x + " " + game.engine().y + " " + game.engine().z);
			}
		} finally {
			Trace.enable(false);
		}
		assertTrue(done[0], "el sector termina");
		assertEquals(8 * 3 * 8, game.counts.get("rotos"));
		return trail;
	}

	@Test
	void unSectorPequenoSaleIgualDosVeces() {
		assertEquals(run(Params.DEFAULT), run(Params.DEFAULT));
	}

	@Test
	void dosSimulacionesALaVezConValoresDistintosNoSeMezclan() {
		Params near = Params.parse(JsonParser.parseString("{\"OrchestratedController.LANE_WIDTH\":1}").getAsJsonObject(), true);
		List<String> plain = run(Params.DEFAULT), changed = run(near);
		assertNotEquals(plain, changed);
		var first = CompletableFuture.supplyAsync(() -> run(Params.DEFAULT));
		var second = CompletableFuture.supplyAsync(() -> run(near));
		assertEquals(plain, first.join());
		assertEquals(changed, second.join());
	}

	/** Un aviso del servidor sobre una casilla que el cliente ya cambió espera a la confirmación. */
	@Test
	void unAvisoNoPisaLoQueElClientePredijo() {
		SimWorld client = world(), server = world();
		SimGame game = new SimGame(client, server, 5, pos -> List.of(), 7);
		ItemStack pickaxe = new ItemStack(Items.NETHERITE_PICKAXE);
		game.inventory().setItem(0, pickaxe);
		game.place(1.5, 5, 1.5, 0, 0, 0, true, 0, 20, 2, 0);
		BlockPos pos = new BlockPos(1, 4, 2);
		game.begin(0);
		game.gameMode().startDestroyBlock(pos, Direction.UP);
		// Tierra se rompe de un golpe: aquí la piedra no, así que se sigue hasta que el cliente la da por rota.
		int tick = 0;
		while (!client.getBlockState(pos).isAir()) {
			game.end();
			game.begin(++tick);
			game.gameMode().continueDestroyBlock(pos, Direction.UP);
		}
		game.external(pos, Blocks.COBBLESTONE.defaultBlockState());
		game.end();
		game.begin(++tick);
		assertTrue(client.getBlockState(pos).isAir(), "sigue lo que predijo");
		for (int i = 0; i < 12; i++) {
			game.end();
			game.begin(++tick);
		}
		assertEquals(server.getBlockState(pos), client.getBlockState(pos));
	}
}
