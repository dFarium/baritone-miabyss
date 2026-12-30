package dev.benchclient.sim;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineTest {
	private static final Keys FORWARD = new Keys(true, false, false, false, false, false);
	private static final Keys SPRINT = new Keys(true, false, false, false, false, true);

	/** Suelo de piedra en y = 0 y aire encima. */
	private static BlockWorld floor() {
		BlockWorld world = new BlockWorld(-20, 0, -20, 20, 6, 60);
		for (int x = -20; x <= 20; x++) {
			for (int z = -20; z <= 60; z++) {
				for (int y = 0; y <= 6; y++) world.set(x, y, z, y == 0 ? "minecraft:stone" : "minecraft:air");
			}
		}
		return world;
	}

	private static Player standing(BlockWorld world) {
		Player player = new Player(world);
		player.reset(0.5, 1, 0.5, 0, -0.0784, 0, true, false, false);
		return player;
	}

	@Test
	void elMotorNoConoceElJuegoNiElReloj() throws IOException {
		Path root = Path.of("src/main/java/dev/benchclient/sim");
		List<String> found = new ArrayList<>();
		int read = 0;
		try (var files = Files.walk(root)) {
			for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
				String text = Files.readString(file);
				read++;
				for (String banned : List.of("net.minecraft", "com.mojang", "net.fabricmc")) {
					if (text.contains(banned)) found.add(file + ": " + banned);
				}
				// La herramienta de validación cronometra; el motor no.
				if (file.getParent().endsWith("tool")) continue;
				for (String banned : List.of("nanoTime", "currentTimeMillis", "sleep(", "Math.random", "Random", "Instant.now")) {
					if (text.contains(banned)) found.add(file + ": " + banned);
				}
			}
		}
		assertTrue(read > 10);
		assertEquals(List.of(), found);
	}

	@Test
	void andarYCorrerLleganASuVelocidad() {
		BlockWorld world = floor();
		assertEquals(0.21586, stride(standing(world), FORWARD), 1e-4);
		assertEquals(0.28061, stride(standing(world), SPRINT), 1e-4);
	}

	private static double stride(Player player, Keys keys) {
		double last = 0;
		for (int i = 0; i < 40; i++) {
			last = player.z;
			player.tick(keys, 0);
		}
		return player.z - last;
	}

	@Test
	void lasMismasOrdenesDanLoMismo() {
		double[] first = run(), second = run();
		for (int i = 0; i < first.length; i++) assertEquals(first[i], second[i]);
	}

	private static double[] run() {
		Player player = standing(floor());
		for (int i = 0; i < 200; i++) {
			player.tick(i % 37 < 20 ? SPRINT : new Keys(false, true, true, false, i % 11 == 0, false), i * 7.3f);
		}
		return new double[] {player.x, player.y, player.z, player.vx, player.vy, player.vz};
	}

	@Test
	void chocaConLaParedYSubeElSalto() {
		BlockWorld world = floor();
		for (int x = -3; x <= 3; x++) {
			world.set(x, 1, 5, "minecraft:stone");
			world.set(x, 2, 5, "minecraft:stone");
		}
		Player player = standing(world);
		for (int i = 0; i < 40; i++) player.tick(FORWARD, 0);
		assertEquals(5 - Player.HALF_WIDTH, player.z, 1e-9);
		assertTrue(player.horizontalCollision);

		Player jumper = standing(floor());
		double top = 0;
		for (int i = 0; i < 12; i++) {
			jumper.tick(new Keys(false, false, false, false, i == 0, false), 0);
			top = Math.max(top, jumper.y);
		}
		assertEquals(2.2522, top, 1e-4);
		assertTrue(jumper.onGround);
	}

	@Test
	void lasFormasQueNoSeConocenSeCuentan() {
		BlockWorld world = floor();
		world.set(0, 1, 3, "minecraft:oak_fence[east=false]");
		assertEquals(1, world.unsupported().size());
		double[][] closed = Shapes.of("minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]");
		double[][] open = Shapes.of("minecraft:oak_door[facing=east,half=lower,hinge=left,open=true,powered=false]");
		assertEquals(3.0 / 16, closed[0][3]);
		assertEquals(3.0 / 16, open[0][5]);
	}

	@Test
	void picarTardaLoDelJuego() {
		float stone = Mining.speed(1.5F, 9, 5, 2, true, true);
		assertTrue(stone >= 1);
		assertEquals(2, ticks(Mining.speed(3, 9, 5, 2, true, true)));
		assertEquals(5, ticks(Mining.speed(1.5F, 9, 5, 2, true, false)));

		Mining mining = new Mining();
		assertTrue(mining.start(1, stone));
		assertFalse(mining.start(1, stone), "una rotura por tick");
		// Tras uno de varios ticks, 5 de espera si no se suelta.
		float ore = Mining.speed(3, 9, 5, 2, true, true);
		mining.start(2, ore);
		assertFalse(mining.advance(2, ore));
		assertTrue(mining.advance(3, ore));
		mining.start(4, ore);
		int tick = 4;
		while (!mining.advance(tick, ore)) tick++;
		assertEquals(4 + Mining.DELAY + 1, tick);
	}

	private static int ticks(float speed) {
		Mining mining = new Mining();
		mining.start(0, speed);
		int tick = 0;
		while (!mining.advance(tick, speed)) tick++;
		return tick + 1;
	}

	@Test
	void elObjetoCaeSeQuedaYSeRecogeTrasLaEspera() {
		BlockWorld world = floor();
		Items items = new Items(world);
		items.add(new Item(1, "piedra", 1, 64, 0.5, 2, 0.5, 0, 0.2, 0, 10));
		items.add(new Item(2, "piedra", 2, 64, 0.7, 2, 0.5, 0, 0.2, 0, 10));
		Player player = standing(world);
		for (int i = 0; i < 9; i++) items.tick(null);
		assertFalse(Items.reaches(player.box(), items.all().get(0)));
		for (int i = 0; i < 80; i++) items.tick(null);
		// Los dos juntos se funden en el que más llevaba.
		assertEquals(1, items.all().size());
		assertEquals(3, items.all().get(0).count);
		assertEquals(1, items.all().get(0).y, 1e-3);
		assertTrue(Items.reaches(player.box(), items.all().get(0)));
	}

	@Test
	void elEcoDelServidorDevuelveElCorrerUnViajeDespues() {
		Player player = standing(floor());
		SprintEcho echo = new SprintEcho(5);
		echo.send(10, true);
		echo.receive(15, player);
		assertFalse(player.sprinting);
		echo.receive(16, player);
		assertTrue(player.sprinting);
	}
}
