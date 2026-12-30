package dev.benchclient.sim.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.sim.BlockWorld;
import dev.benchclient.sim.Keys;
import dev.benchclient.sim.Player;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.Test;

/** Una prueba por situación: buscador y seguidor moviendo al jugador del motor. */
class PathTest {
	/** El jugador del motor como `Body`; el mundo lo cambia cada prueba. */
	static final class Rig implements Body {
		final BlockWorld world = new BlockWorld(-32, 20, -32, 160, 60, 160);
		final Player player = new Player(world);
		final List<double[]> others = new ArrayList<>();
		final List<PathFollower.Computation> log = new ArrayList<>();
		final PathFollower follower = new PathFollower(new EngineTerrain(world), this, log::add);
		Keys keys = Keys.NONE;
		float yaw;
		int ticks;
		int doorUses;
		double lowest = 1000;

		/** Suelo de piedra bajo y = 38 y aire encima, de 0 a `size` en X y Z. */
		Rig(int size) {
			fill(-1, 20, -1, size + 1, 46, size + 1, "minecraft:air");
			fill(0, 20, 0, size, 37, size, "minecraft:stone");
		}

		Rig() {
			this(20);
		}

		void fill(int x0, int y0, int z0, int x1, int y1, int z1, String state) {
			for (int x = x0; x <= x1; x++) {
				for (int y = y0; y <= y1; y++) {
					for (int z = z0; z <= z1; z++) world.set(x, y, z, state);
				}
			}
		}

		void place(double x, double y, double z) {
			player.reset(x, y, z, 0, -0.0784, 0, true, false, false);
		}

		/** Corre hasta que el seguidor suelta el destino; `each` puede cambiar el mundo. */
		void run(Spot goal, Integer maxFall, IntConsumer each) {
			follower.go(goal, maxFall);
			while (follower.active() && ticks < 3000) {
				each.accept(ticks);
				keys = Keys.NONE;
				follower.follow();
				player.tick(keys, yaw);
				lowest = Math.min(lowest, player.y);
				ticks++;
			}
			assertFalse(follower.active(), "se colgó en " + where());
		}

		void arrives(Spot goal, Integer maxFall) {
			run(goal, maxFall, tick -> {});
			arrived(goal);
		}

		void arrived(Spot goal) {
			assertNull(follower.failure(), where());
			assertEquals(goal.x() + 0.5, player.x, 0.4, where());
			assertEquals(goal.z() + 0.5, player.z, 0.4, where());
			assertEquals(goal.y(), player.y, 0.01, where());
		}

		void fails(Spot goal, Integer maxFall, Route.Failure why) {
			run(goal, maxFall, tick -> {});
			assertEquals(why, follower.failure(), where());
		}

		List<Spot> path() {
			return log.getLast().route().spots();
		}

		private String where() {
			return "en " + player.x + " " + player.y + " " + player.z + ", tick " + ticks;
		}

		@Override public double x() { return player.x; }
		@Override public double y() { return player.y; }
		@Override public double z() { return player.z; }
		@Override public double vx() { return player.vx; }
		@Override public double vz() { return player.vz; }
		@Override public boolean onGround() { return player.onGround; }
		@Override public float yaw() { return yaw; }
		@Override public List<double[]> others() { return others; }

		@Override
		public void drive(Keys keys, float yaw) {
			this.keys = keys;
			this.yaw = yaw;
		}

		@Override
		public void openDoor(Spot door) {
			doorUses++;
			for (int y = door.y() - 1; y <= door.y() + 1; y++) {
				String state = world.state(door.x(), y, door.z());
				if (state.contains("_door[")) world.set(door.x(), y, door.z(), state.replace("open=false", "open=true"));
			}
		}
	}

	@Test
	void enLlanoCorreEnDiagonalYLlega() {
		Rig rig = new Rig();
		rig.place(1.5, 38, 1.5);
		rig.arrives(new Spot(17, 38, 9), null);
		// En línea recta son 17,9 bloques: corriendo, unos 70 ticks.
		assertTrue(rig.ticks < 90, "tardó " + rig.ticks);
	}

	@Test
	void sueloAMedioExcavarConHuecosYEscalones() {
		Rig rig = new Rig(30);
		// Carriles picados uno sí y uno no, a dos hondos, con pasos alternos, y bloques sueltos encima.
		for (int x = 4; x <= 24; x += 4) {
			int gap = x % 8 == 4 ? 28 : 2;
			rig.fill(x, 36, 0, x + 1, 37, 30, "minecraft:air");
			rig.fill(x, 36, gap, x + 1, 37, gap, "minecraft:stone");
		}
		for (int z = 4; z < 30; z += 5) rig.fill(2, 38, z, 3, 38, z, "minecraft:stone");
		rig.place(1.5, 38, 1.5);
		rig.arrives(new Spot(27, 38, 15), 1);
		assertTrue(rig.lowest > 37.9, "cayó a un hueco: " + rig.lowest);
	}

	@Test
	void saleDeUnCarrilHondoPorEscalones() {
		Rig rig = new Rig();
		rig.fill(5, 35, 0, 7, 37, 20, "minecraft:air");
		rig.fill(7, 35, 2, 7, 36, 2, "minecraft:stone");
		rig.fill(7, 35, 3, 7, 35, 3, "minecraft:stone");
		rig.place(5.5, 35, 12.5);
		rig.arrives(new Spot(15, 38, 12), null);
	}

	@Test
	void rampaAbajoYArriba() {
		Rig rig = new Rig();
		rig.fill(0, 26, 0, 20, 33, 20, "minecraft:stone");
		// Un peldaño de un bloque de ancho contra la pared: de y = 37 a y = 30, con tres de alto.
		for (int i = 0; i < 8; i++) rig.fill(3 + i, 37 - i, 5, 3 + i, 39 - i, 5, "minecraft:air");
		rig.place(1.5, 38, 5.5);
		rig.arrives(new Spot(10, 30, 5), null);
		rig.arrives(new Spot(1, 38, 5), null);
	}

	@Test
	void caeHastaLaAlturaPermitidaYNoMas() {
		Rig rig = new Rig();
		rig.fill(8, 33, 0, 20, 37, 20, "minecraft:air");
		rig.fill(8, 32, 0, 20, 32, 20, "minecraft:stone");
		rig.place(3.5, 38, 3.5);
		rig.fails(new Spot(12, 33, 3), null, Route.Failure.SIN_CAMINO);
		assertEquals(38, rig.player.y, 0.01);
		rig.arrives(new Spot(12, 33, 3), 5);
		// Volver no se puede: cinco bloques no se suben sin colocar.
		rig.fails(new Spot(3, 38, 3), 5, Route.Failure.SIN_CAMINO);
	}

	@Test
	void laCaidaNoSePasaDeUnaRepisaEstrecha() {
		Rig rig = new Rig();
		rig.fill(8, 30, 0, 20, 37, 20, "minecraft:air");
		rig.fill(8, 34, 3, 8, 34, 3, "minecraft:stone");
		rig.fill(9, 30, 3, 9, 30, 3, "minecraft:lava");
		rig.place(2.5, 38, 3.5);
		rig.arrives(new Spot(8, 35, 3), null);
		assertTrue(rig.lowest > 34.9, "se pasó de la repisa: " + rig.lowest);
	}

	@Test
	void depositoEntreCofresYSusAccesos() {
		Rig rig = new Rig();
		// Fila de cofres dobles con un pasillo detrás: se rodea sin pisarlos.
		rig.fill(4, 38, 8, 14, 38, 8, "minecraft:chest[facing=north,type=single,waterlogged=false]");
		rig.place(8.5, 38, 2.5);
		rig.arrives(new Spot(8, 38, 9), null);
		assertTrue(rig.path().stream().noneMatch(spot -> spot.z() == 8 && spot.x() >= 4 && spot.x() <= 14));
		rig.fails(new Spot(8, 38, 8), null, Route.Failure.DESTINO_OCUPADO);
	}

	@Test
	void abreLaPuertaDelCuartoSeguroAlEntrarYAlSalir() {
		for (String facing : new String[] {"north", "south"}) {
			Rig rig = new Rig();
			rig.fill(8, 38, 8, 12, 40, 12, "minecraft:stone");
			rig.fill(9, 38, 9, 11, 39, 11, "minecraft:air");
			String door = "minecraft:oak_door[facing=" + facing + ",half=%s,hinge=left,open=false,powered=false]";
			rig.world.set(10, 38, 8, door.formatted("lower"));
			rig.world.set(10, 39, 8, door.formatted("upper"));
			rig.place(3.5, 38, 3.5);
			rig.arrives(new Spot(10, 38, 10), null);
			assertEquals(1, rig.doorUses);
			rig.world.set(10, 38, 8, door.formatted("lower"));
			rig.world.set(10, 39, 8, door.formatted("upper"));
			rig.arrives(new Spot(3, 38, 3), null);
			assertEquals(2, rig.doorUses);
		}
	}

	@Test
	void rodeaLavaYAguaYNoCaeEnEllas() {
		for (String liquid : new String[] {"minecraft:lava[level=0]", "minecraft:water[level=3]"}) {
			Rig rig = new Rig();
			rig.fill(8, 37, 0, 9, 37, 15, liquid);
			rig.place(2.5, 38, 5.5);
			rig.arrives(new Spot(16, 38, 5), null);
			assertTrue(rig.lowest > 37.99, "tocó el líquido: " + rig.lowest);

			Rig deep = new Rig();
			deep.fill(8, 34, 0, 20, 37, 20, "minecraft:air");
			deep.fill(8, 34, 0, 20, 34, 20, liquid);
			deep.fill(8, 33, 0, 20, 33, 20, "minecraft:stone");
			deep.place(3.5, 38, 3.5);
			deep.fails(new Spot(12, 34, 3), 8, Route.Failure.DESTINO_OCUPADO);
			assertEquals(38, deep.player.y, 0.01);
		}
	}

	@Test
	void rodeaAOtroJugadorEnElPaso() {
		Rig rig = new Rig();
		rig.others.add(new double[] {8.5, 38, 5.5});
		rig.place(2.5, 38, 5.5);
		rig.arrives(new Spot(16, 38, 5), null);
		assertFalse(rig.path().contains(new Spot(8, 38, 5)));
	}

	@Test
	void unJugadorQueApareceHaceRecalcular() {
		Rig rig = new Rig();
		rig.place(2.5, 38, 5.5);
		rig.run(new Spot(16, 38, 5), null, tick -> {
			if (tick == 10) rig.others.add(new double[] {rig.player.x + 2, 38, 5.5});
		});
		rig.arrived(new Spot(16, 38, 5));
		assertTrue(rig.log.stream().anyMatch(c -> c.reason().equals("jugador")));
	}

	@Test
	void recalculaCuandoElMundoCambia() {
		Rig rig = new Rig();
		rig.place(2.5, 38, 5.5);
		Object[] first = new Object[1];
		rig.run(new Spot(16, 38, 5), null, tick -> {
			if (tick == 8) {
				first[0] = rig.follower.path();
				rig.fill(9, 36, 0, 10, 37, 14, "minecraft:air");
			}
		});
		rig.arrived(new Spot(16, 38, 5));
		assertTrue(rig.lowest > 37.99, "cayó: " + rig.lowest);
		assertTrue(rig.log.size() > 1);
		assertNotSame(first[0], rig.log.getLast().route());
	}

	@Test
	void atascadoSinSaberPorQueAbandonaConMotivo() {
		Rig rig = new Rig();
		rig.place(2.5, 38, 5.5);
		rig.follower.go(new Spot(16, 38, 5), null);
		// El jugador no se mueve por mucho que se le pida: ni el mundo ni el motor lo explican.
		while (rig.follower.active() && rig.ticks < 1000) {
			rig.follower.follow();
			rig.ticks++;
		}
		assertEquals(Route.Failure.ATASCADO, rig.follower.failure());
		assertTrue(rig.ticks < 200, "tardó " + rig.ticks);
	}

	@Test
	void sinCargarNoSeSuponeAire() {
		Rig rig = new Rig();
		rig.fill(8, 20, -1, 9, 46, 21, "?");
		rig.place(2.5, 38, 5.5);
		// Se anda hasta el borde de lo cargado, y como no se carga más, se abandona allí.
		rig.fails(new Spot(16, 38, 5), null, Route.Failure.SIN_CAMINO_CON_HUECOS_SIN_CARGAR);
		assertEquals(7.5, rig.player.x, 0.4);
		rig.fails(new Spot(8, 38, 5), null, Route.Failure.DESTINO_SIN_CARGAR);
		rig.fails(new Spot(5, 42, 5), null, Route.Failure.DESTINO_SIN_SUELO);
	}

	@Test
	void conElDestinoSinCargarAndaHastaElBordeYRecalcula() {
		Rig rig = new Rig(128);
		rig.fill(40, 38, 0, 40, 39, 100, "minecraft:stone");
		// Solo se ven 24 bloques por delante: lo demás se carga al acercarse.
		int[] loaded = {24};
		rig.fill(loaded[0], 20, -1, 129, 46, 129, "?");
		rig.place(2.5, 38, 5.5);
		rig.run(new Spot(100, 38, 5), null, tick -> {
			while (loaded[0] < Math.min(129, rig.player.x + 24)) {
				int x = loaded[0]++;
				rig.fill(x, 20, -1, x, 46, 129, "minecraft:air");
				if (x <= 128) rig.fill(x, 20, 0, x, 37, 128, "minecraft:stone");
				if (x == 40) rig.fill(40, 38, 0, 40, 39, 100, "minecraft:stone");
			}
		});
		rig.arrived(new Spot(100, 38, 5));
		assertTrue(rig.log.stream().anyMatch(c -> c.reason().equals("frontera")));
		assertTrue(rig.log.getFirst().route().partial());
	}

	@Test
	void parteDeEncimaDeUnCofreYDeUnBordeSobreElVacio() {
		Rig chest = new Rig();
		chest.fill(8, 38, 8, 9, 38, 8, "minecraft:chest[facing=north,type=single,waterlogged=false]");
		for (double x : new double[] {8.5, 8.95, 9.3}) {
			chest.place(x, 38.875, 8.5);
			chest.arrives(new Spot(14, 38, 14), null);
		}
		Rig edge = new Rig();
		edge.fill(6, 30, 0, 20, 37, 20, "minecraft:air");
		edge.fill(6, 37, 10, 20, 37, 10, "minecraft:stone");
		// El centro del jugador ya está fuera del bloque que lo sostiene.
		for (double z : new double[] {2.5, 7.2, 10.5}) {
			edge.place(6.25, 38, z);
			edge.arrives(new Spot(2, 38, 2), null);
			edge.place(6.25, 38, z);
			edge.arrives(new Spot(15, 38, 10), null);
			assertTrue(edge.lowest > 37.9, "cayó: " + edge.lowest);
		}
	}

	@Test
	void destinoInalcanzableEnUnPisoEnteroFallaEnElActo() {
		Rig rig = new Rig(128);
		rig.fill(60, 38, 60, 64, 41, 64, "minecraft:stone");
		rig.fill(62, 38, 62, 62, 39, 62, "minecraft:air");
		rig.place(2.5, 38, 2.5);
		rig.fails(new Spot(62, 38, 62), null, Route.Failure.SIN_CAMINO);
		assertEquals(1, rig.ticks);
	}

	@Test
	void abrePuertasEnLasCuatroOrientaciones() {
		for (String facing : new String[] {"east", "west"}) {
			for (String hinge : new String[] {"left", "right"}) {
				Rig rig = new Rig();
				rig.fill(8, 38, 8, 12, 40, 12, "minecraft:stone");
				rig.fill(9, 38, 9, 11, 39, 11, "minecraft:air");
				String door = "minecraft:oak_door[facing=" + facing + ",half=lower,hinge=" + hinge + ",open=false,powered=false]";
				rig.world.set(8, 38, 10, door);
				rig.world.set(8, 39, 10, door.replace("lower", "upper"));
				rig.place(3.5, 38, 3.5);
				rig.arrives(new Spot(10, 38, 10), null);
				assertEquals(1, rig.doorUses);
			}
		}
	}

	/** Terrenos revueltos (columnas, hoyos y lava, sacados de una cuenta fija): toda ruta encontrada se tiene que poder andar. */
	@Test
	void enTerrenosRevueltosLlegaSiempreQueHayRuta() {
		int found = 0, failed = 0;
		List<String> bad = new ArrayList<>();
		for (int seed = 0; seed < 150; seed++) {
			Rig rig = new Rig(24);
			long state = seed * 6364136223846793005L + 1442695040888963407L;
			for (int x = 0; x <= 24; x++) {
				for (int z = 0; z <= 24; z++) {
					state = state * 6364136223846793005L + 1442695040888963407L;
					int roll = (int) (state >>> 40) % 100;
					if (roll < 10) rig.fill(x, 38, z, x, 38, z, "minecraft:stone");
					else if (roll < 13) rig.fill(x, 38, z, x, 39, z, "minecraft:stone");
					else if (roll < 26) rig.fill(x, 37, z, x, 37, z, "minecraft:air");
					else if (roll < 32) rig.fill(x, 35, z, x, 37, z, "minecraft:air");
					else if (roll < 35) rig.fill(x, 37, z, x, 37, z, "minecraft:lava");
				}
			}
			rig.fill(1, 37, 1, 1, 37, 1, "minecraft:stone");
			rig.fill(1, 38, 1, 1, 39, 1, "minecraft:air");
			rig.place(1.5, 38, 1.5);
			for (Spot goal : new Spot[] {new Spot(22, 38, 22), new Spot(3, 38, 21), new Spot(20, 38, 2), new Spot(1, 38, 1)}) {
				if (!new PathFinder(new EngineTerrain(rig.world)).find(new Spot((int) Math.floor(rig.player.x),
					(int) Math.floor(rig.player.y + 0.2), (int) Math.floor(rig.player.z)), goal, null).found()) continue;
				int start = rig.ticks = 0;
				rig.run(goal, null, tick -> {});
				found++;
				if (rig.follower.failure() != null || Math.abs(rig.player.y - goal.y()) > 0.01) {
					failed++;
					bad.add(seed + "→" + goal + " " + rig.follower.failure() + " " + rig.player.x + " " + rig.player.y + " " + rig.player.z);
					break;
				}
			}
		}
		assertTrue(found > 200, "solo " + found);
		assertEquals(0, failed, "de " + found + ": " + bad.stream().limit(5).toList());
	}

	/** Coste, con `PATH_MIDE`: queda en `build/rutas-rendimiento.md`. */
	@Test
	void coste() throws java.io.IOException {
		org.junit.jupiter.api.Assumptions.assumeTrue(System.getenv("PATH_MIDE") != null);
		Rig rig = new Rig(128);
		for (int x = 4; x < 128; x += 6) rig.fill(x, 38, 0, x, 39, 120, "minecraft:stone");
		rig.fill(60, 38, 122, 64, 41, 126, "minecraft:stone");
		rig.fill(62, 38, 124, 62, 39, 124, "minecraft:air");
		PathFinder finder = new PathFinder(new EngineTerrain(rig.world));
		StringBuilder text = new StringBuilder();
		Spot from = new Spot(1, 38, 1);
		for (Spot goal : new Spot[] {new Spot(1, 38, 9), new Spot(13, 38, 17), new Spot(127, 38, 1), new Spot(62, 38, 124)}) {
			Route route = null;
			for (int i = 0; i < 200; i++) route = finder.find(from, goal, null);
			long before = System.nanoTime();
			for (int i = 0; i < 100; i++) route = finder.find(from, goal, null);
			text.append(goal + ": " + route.failure() + ", " + route.spots().size() + " casillas, " + route.expanded() + " abiertas, "
				+ (System.nanoTime() - before) / 100 / 1000 + " µs\n");
		}
		for (int round = 0; round < 3; round++) {
			rig.ticks = 0;
			long ticks = 0, before = System.nanoTime();
			for (int i = 0; i < 100; i++) {
				rig.place(1.5, 38, 1.5);
				rig.ticks = 0;
				rig.arrives(new Spot(30, 38, 25), null);
				ticks += rig.ticks;
			}
			text.append("búsqueda, seguidor y física: " + ticks + " ticks, " + Math.round(ticks / ((System.nanoTime() - before) / 1e9)) + " ticks/s\n");
		}
		java.nio.file.Files.writeString(java.nio.file.Path.of("build/rutas-rendimiento.md"), text);
	}

	@Test
	void cancelarDejaDeMandarAlInstante() {
		Rig rig = new Rig();
		rig.place(2.5, 38, 5.5);
		rig.follower.go(new Spot(16, 38, 5), null);
		rig.follower.follow();
		assertTrue(rig.follower.pathing() && !rig.follower.idle());
		rig.follower.cancel();
		assertTrue(rig.follower.idle() && !rig.follower.active() && rig.follower.path() == null);
	}
}
