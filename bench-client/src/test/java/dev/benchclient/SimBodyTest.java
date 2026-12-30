package dev.benchclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.core.Burn;
import dev.benchclient.core.Supplies;
import dev.benchclient.core.Toss;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Walls;
import dev.benchclient.core.Worker;
import dev.benchclient.simgame.VanillaData;
import dev.benchclient.simgame.body.Hunger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.IntPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Unit;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.inventory.ContainerInput;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** El código del worker sobre el cuerpo simulado. Cada escenario se corre dos veces y debe salir igual. */
class SimBodyTest {
	private static final int ROUND_TRIP = 5;

	@BeforeAll
	static void start() {
		VanillaData.start();
	}

	/** Roca, con una sala de aire entre las esquinas dadas. */
	private record Scene(SimWorld client, SimWorld server, SimGame game) {
		static Scene room(int x0, int y0, int z0, int x1, int y1, int z1) {
			SimWorld client = new SimWorld(-8, -4, -8, 15, 12, 15), server = new SimWorld(-8, -4, -8, 15, 12, 15);
			for (BlockPos pos : BlockPos.betweenClosed(-8, -4, -8, 15, 12, 15)) {
				boolean air = pos.getX() >= x0 && pos.getX() <= x1 && pos.getY() >= y0 && pos.getY() <= y1 && pos.getZ() >= z0 && pos.getZ() <= z1;
				BlockState state = air ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState();
				client.set(pos.immutable(), state);
				server.set(pos.immutable(), state);
			}
			SimGame game = new SimGame(client, server, ROUND_TRIP, pos -> List.of(), 7);
			ItemStack pickaxe = new ItemStack(Items.NETHERITE_PICKAXE);
			pickaxe.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
			game.inventory().setItem(0, pickaxe);
			return new Scene(client, server, game);
		}

		void set(int x, int y, int z, BlockState state) {
			client.set(new BlockPos(x, y, z), state);
			server.set(new BlockPos(x, y, z), state);
		}

		/** Ticks enteros hasta que `step` devuelve false; lo que hizo en cada uno. */
		List<String> run(int limit, IntPredicate step) {
			List<String> trail = new ArrayList<>();
			Trace.enable(true);
			try {
				for (int tick = (int) game.tick() + 1; tick <= limit; tick++) {
					game.begin(tick);
					Trace.begin();
					boolean more = step.test(tick);
					Trace.finish(game.options().keyUp().isDown());
					String state = Trace.current().text();
					game.end();
					trail.add(tick + " " + state + " " + game.engine().x + " " + game.engine().y + " " + game.engine().z + " "
						+ game.player().getHealth() + " " + game.player().getFoodData().getFoodLevel() + " " + game.counts);
					if (!more) break;
				}
			} finally {
				Trace.enable(false);
			}
			return trail;
		}
	}

	private static int count(SimGame game, net.minecraft.world.item.Item item) {
		return game.inventory().getNonEquipmentItems().stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
	}

	/** Beber y comer a mitad de carril: `ConsumeTask` y `MineTask` en el mismo `Worker`. */
	private static List<String> consume() {
		Scene scene = Scene.room(-8, 5, -8, 15, 12, 15);
		SimGame game = scene.game;
		game.place(1.5, 5, 1.5, 0, 0, 0, true, 0, 9, 0, 0);
		game.vitals().hunger(0, 0, Hunger.Difficulty.EASY);
		ItemStack potion = new ItemStack(Items.POTION);
		potion.set(DataComponents.POTION_CONTENTS, new PotionContents(Optional.empty(), Optional.empty(),
			List.of(new MobEffectInstance(MobEffects.HASTE, 3600, 1)), Optional.empty()));
		game.inventory().setItem(1, potion);
		// Fuera de la barra: obliga al intercambio.
		game.inventory().setItem(10, new ItemStack(Items.BREAD, 8));
		boolean[] done = {false};
		Area area = new Area(0, 2, 0, 7, 4, 7);
		ConsumeTask consume = new ConsumeTask(game, () -> new Supplies.Status(Supplies.Situation.MINING, ConsumeTask.hasteTicks(game.player()),
			() -> 1000, false, game.player().getFoodData().getFoodLevel(), game.player().getHealth() < 20), alert -> {});
		Worker worker = new Worker();
		worker.add(consume);
		worker.add(SectorSim.sector(game, scene.client, area, area, List.of(), 20, false, true, done));
		List<String> trail = scene.run(3000, tick -> {
			worker.observe();
			worker.tick();
			return !done[0];
		});
		assertTrue(done[0], "el sector termina");
		// Tandas seguidas de ticks comiendo o bebiendo: 37 de uso, más elegir casilla y, el primer pan, traerlo a la barra.
		List<Integer> runs = new ArrayList<>();
		int length = 0;
		for (String line : trail) {
			String state = line.split(" ")[1];
			if (state.equals("come") || state.equals("bebe")) length++;
			else if (length > 0) {
				runs.add(length);
				length = 0;
			}
		}
		// Pan 40 (con intercambio), poción 39 y pan 39, seguidos. En el juego beber tardó 39 y 40.
		assertEquals(List.of(118), runs);
		assertEquals(1, game.counts.get("bebidas"));
		assertEquals(2, game.counts.get("comidas"));
		assertEquals(1, count(game, Items.GLASS_BOTTLE));
		assertEquals(6, count(game, Items.BREAD));
		assertEquals(2, game.vitals().haste());
		return trail;
	}

	/** Un hueco en la pared y, la segunda vez, otro jugador que se mete cuando se va a tapar. */
	private static List<String> patch(long intruderAt, long[] sent) {
		Scene scene = Scene.room(0, 0, 0, 7, 2, 7);
		scene.set(-1, 0, 3, Blocks.AIR.defaultBlockState());
		SimGame game = scene.game;
		game.inventory().setItem(1, new ItemStack(Items.COBBLESTONE, 64));
		game.place(1.5, 0, 3.5, 0, 0, 0, true, 90, 20, 0, 0);
		if (intruderAt >= 0) game.vitals().intruder(intruderAt + 1, intruderAt + 6, -0.5, 0, 3.5);
		Walls.Cube cube = new Walls.Cube(0, 0, 0, 7, 2, 7);
		Walls walls = new Walls(cube, cube, List.of());
		WallRepair repair = new WallRepair(new Area(0, 0, 0, 7, 2, 7), walls, new Miner(new Area(0, 0, 0, 7, 2, 7)), () -> true);
		List<String> trail = scene.run(600, tick -> {
			boolean finished = repair.tick(game);
			if (sent != null && sent[0] < 0 && scene.client.getBlockState(new BlockPos(-1, 0, 3)).is(Blocks.COBBLESTONE)) sent[0] = tick;
			return !finished || tick < 80;
		});
		assertTrue(scene.server.getBlockState(new BlockPos(-1, 0, 3)).is(Blocks.COBBLESTONE), "queda tapado " + trail.size() + " " + trail.getLast() + " | " + trail.getFirst());
		assertTrue(scene.client.getBlockState(new BlockPos(-1, 0, 3)).is(Blocks.COBBLESTONE));
		assertEquals(63, count(game, Items.COBBLESTONE));
		assertEquals(1, game.counts.get("puestos"));
		assertEquals(intruderAt >= 0 ? 1 : null, game.counts.get("puestas rechazadas"));
		return trail;
	}

	/** Amenaza y golpe: retirada por la puerta abierta al cuarto, la cierra y vuelve a estar libre tras la calma. */
	private static List<String> retreat() {
		Scene scene = Scene.room(0, 0, 0, 7, 2, 2);
		// Tabique en x = 3 con la puerta en z = 1. Abierta: abrirla al pasar es cosa de la ruta, que no se simula.
		for (int y = 0; y <= 2; y++) for (int z = 0; z <= 2; z++) scene.set(3, y, z, Blocks.STONE.defaultBlockState());
		BlockState door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, net.minecraft.core.Direction.EAST)
			.setValue(DoorBlock.OPEN, true);
		scene.set(3, 0, 1, door);
		scene.set(3, 1, 1, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
		SimGame game = scene.game;
		// A menos de 1,2 del sitio: se llega andando en recto, sin ruta.
		game.place(3.4, 0, 1.5, 0, 0, 0, true, -90, 20, 0, 0);
		game.vitals().scare().show(10, 100, "silkfang", 0.5, 0, 1.5);
		game.vitals().scare().hit(20, 999, 4);
		DepositTask.Depot spot = new DepositTask.Depot(new BlockPos(5, 0, 1), 4.5, 0, 1.5, null);
		SafetyTask safety = new SafetyTask(game, new SafetyTask.Context(() -> spot, depot -> true, () -> false, () -> false, () -> false,
			() -> false, () -> false, () -> true, alert -> {}));
		Worker worker = new Worker();
		worker.add(safety);
		boolean[] retreated = {false};
		float[] lowest = {20};
		List<String> trail = scene.run(900, tick -> {
			worker.observe();
			worker.tick();
			retreated[0] |= safety.retreating();
			lowest[0] = Math.min(lowest[0], game.player().getHealth());
			return !retreated[0] || safety.retreating();
		});
		assertTrue(retreated[0]);
		assertFalse(safety.retreating(), "vuelve tras la calma");
		assertEquals(16, lowest[0]);
		assertEquals(4.5, game.engine().x, 0.6);
		assertFalse(scene.server.getBlockState(new BlockPos(3, 0, 1)).getValue(DoorBlock.OPEN), "cerró la puerta");
		assertFalse(scene.server.getBlockState(new BlockPos(3, 1, 1)).getValue(DoorBlock.OPEN));
		assertEquals(1, game.counts.get("puertas"));
		return trail;
	}

	/** Muere a mitad de retirada. Reaparecer lo hace aquí el escenario, como `OrchestratedController`. */
	private static List<String> death() {
		Scene scene = Scene.room(0, 0, 0, 7, 2, 2);
		SimGame game = scene.game;
		game.place(1.5, 0, 1.5, 0, 0, 0, true, 0, 12, 2, 0);
		DepositTask.Depot spot = new DepositTask.Depot(new BlockPos(5, 0, 1), 1.5, 0, 1.5, null);
		boolean[] dead = {false};
		String[] cause = {null};
		SafetyTask safety = new SafetyTask(game, new SafetyTask.Context(() -> spot, depot -> true, () -> dead[0], () -> false, () -> false,
			() -> false, () -> false, () -> true, alert -> {}));
		Worker worker = new Worker();
		worker.add(safety);
		List<String> trail = scene.run(120, tick -> {
			if (tick == 10) game.vitals().kill("kill");
			String died = game.died();
			if (died != null) {
				cause[0] = died;
				dead[0] = true;
				safety.died();
			}
			if (tick == 60) game.player().respawn();
			worker.observe();
			worker.tick();
			return true;
		});
		assertEquals("kill", cause[0]);
		assertEquals(20, game.player().getHealth());
		assertEquals(20, game.vitals().serverHealth());
		assertNull(game.player().getEffect(MobEffects.HASTE));
		assertEquals(Worker.State.DEAD, safety.state(), "sigue detenido hasta que lo reactiven");
		return trail;
	}

	/** `Burn` y `Toss` reales tiran la piedra a la lava; luego el jugador cae dentro y sale ardiendo. */
	private static List<String> lava() {
		Scene scene = Scene.room(0, 0, 0, 7, 3, 2);
		scene.set(4, 0, 1, Blocks.LAVA.defaultBlockState());
		SimGame game = scene.game;
		game.inventory().setItem(1, new ItemStack(Items.COBBLESTONE, 64));
		game.inventory().setItem(12, new ItemStack(Items.COBBLESTONE, 32));
		game.place(2.5, 0, 1.5, 0, 0, 0, true, 0, 20, 0, 0);
		Toss.World world = new Toss.World() {
			@Override
			public boolean collides(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
				for (BlockPos pos : BlockPos.betweenClosed((int) Math.floor(minX), (int) Math.floor(minY), (int) Math.floor(minZ),
					(int) Math.floor(maxX), (int) Math.floor(maxY), (int) Math.floor(maxZ))) {
					if (scene.client.getBlockState(pos).is(Blocks.STONE) && maxX > pos.getX() && maxY > pos.getY() && maxZ > pos.getZ()) return true;
				}
				return false;
			}

			@Override
			public boolean lava(int x, int y, int z) {
				return scene.client.getBlockState(new BlockPos(x, y, z)).is(Blocks.LAVA);
			}
		};
		Burn burn = new Burn(new Burn.Station() {
			@Override
			public boolean still() {
				return game.player().onGround();
			}

			@Override
			public boolean aim() {
				Game.Body player = game.player();
				var pitch = Toss.pitch(world, player.getX(), player.getEyeY(), player.getZ(), 4, 0, 1);
				if (pitch.isEmpty()) return false;
				player.setYRot(Toss.yaw(player.getX(), player.getZ(), 4, 1));
				player.setXRot((float) pitch.getAsDouble());
				return true;
			}

			@Override
			public boolean steady() {
				return true;
			}

			@Override
			public List<Integer> surplus() {
				List<Integer> slots = new ArrayList<>();
				for (int slot = 0; slot < 36; slot++) if (game.inventory().getItem(slot).is(Items.COBBLESTONE)) slots.add(slot < 9 ? 36 + slot : slot);
				return slots;
			}

			@Override
			public boolean stone(int slot) {
				return game.inventory().getItem(slot < 36 ? slot : slot - 36).is(Items.COBBLESTONE);
			}

			@Override
			public int stoneCount() {
				return count(game, Items.COBBLESTONE);
			}

			@Override
			public void toss(int slot) {
				game.gameMode().handleContainerInput(0, slot, 1, ContainerInput.THROW, game.player());
			}
		});
		boolean[] burned = {false};
		List<String> trail = new ArrayList<>(scene.run(200, tick -> {
			if (!burned[0]) burned[0] = burn.tick();
			return true;
		}));
		assertTrue(burned[0]);
		assertFalse(burn.unavailable());
		assertEquals(96, burn.burned());
		assertEquals(96, game.counts.get("quemados"));
		assertEquals(20, game.vitals().serverHealth());
		game.teleport(4.5, 0, 1.5);
		trail.addAll(scene.run(204, tick -> true));
		assertEquals(16, game.vitals().serverHealth(), "un golpe de 4 cada 10 ticks como mucho");
		game.teleport(1.5, 0, 1.5);
		trail.addAll(scene.run(600, tick -> true));
		assertEquals(0, game.vitals().fireTicks());
		// El primero cae dentro del enfriamiento del golpe de lava: entran 14.
		assertEquals(2, game.player().getHealth(), "golpes de fuego fuera de la lava");
		return trail;
	}

	/** Tres peldaños de rampa hacia el este, con `RampTask`. */
	private static List<String> ramp() {
		Scene scene = Scene.room(-1, 5, 1, 0, 7, 1);
		SimGame game = scene.game;
		game.inventory().setItem(1, new ItemStack(Items.COBBLESTONE, 64));
		game.place(0.5, 5, 1.5, 0, 0, 0, true, -90, 20, 2, 0);
		List<BlockPos> steps = List.of(new BlockPos(1, 4, 1), new BlockPos(2, 3, 1), new BlockPos(3, 2, 1));
		RampTask ramp = new RampTask(game, steps, new BlockPos(0, 5, 1), false, () -> true);
		Worker worker = new Worker();
		worker.add(ramp);
		List<String> trail = scene.run(600, tick -> {
			worker.observe();
			worker.tick();
			return !ramp.finished();
		});
		assertTrue(ramp.finished(), trail.getLast());
		assertEquals(0, ramp.remaining());
		assertEquals(3, game.engine().x - 0.5, 0.6);
		return trail;
	}

	@Test
	void comeYBebeAMitadDeCarril() {
		assertEquals(consume(), consume());
	}

	@Test
	void parcheRechazadoYReintento() {
		long[] sent = {-1};
		patch(-1, sent);
		assertTrue(sent[0] > 0);
		assertEquals(patch(sent[0], null), patch(sent[0], null));
	}

	@Test
	void retiradaPorLaPuerta() {
		assertEquals(retreat(), retreat());
	}

	@Test
	void muerteYReaparicion() {
		assertEquals(death(), death());
	}

	@Test
	void piedraALaLavaYJugadorArdiendo() {
		assertEquals(lava(), lava());
	}

	@Test
	void unTramoDeRampa() {
		assertEquals(ramp(), ramp());
	}
}
