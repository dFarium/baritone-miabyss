package dev.benchclient;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dev.benchclient.sim.batch.MapResult;
import dev.benchclient.sim.batch.Simulation;
import dev.benchclient.sim.dispatch.Dispatcher;
import dev.benchclient.sim.dispatch.LocalHub;
import dev.benchclient.sim.dispatch.LocalLink;
import dev.benchclient.sim.dispatch.Plan;
import dev.benchclient.sim.ore.VeinField;
import dev.benchclient.simgame.Loot;
import dev.benchclient.simgame.VanillaData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * La corrida entera: N workers con su `OrchestratedController` de verdad sobre un mismo mundo, hablando con el reparto
 * en memoria, por turnos dentro del tick. Lo que aún no está en `SimGame` lo pone {@link Substitutes}.
 *
 * <p>Claves de configuración (con su valor por defecto en `used`): `sim.*`, `sustituto.*`, `vetas.*` y `orq.*`.
 */
public final class FullSim implements Simulation {
	/** El suelo del área. */
	private static final int FLOOR = 40;
	private static final int MARGIN = 8;
	private static final Gson GSON = new Gson();

	private static final class Enchants {
		static final net.minecraft.core.Holder<Enchantment> EFFICIENCY = VanillaRegistries.createWorldLookup()
			.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.EFFICIENCY);
	}

	/** Un mineral puesto por una veta, hasta que alguien lo pique. */
	private static final class Ore {
		BlockPos pos;
		String type;
		double distance;
		long appeared, mined = -1;
		double cost;
	}

	private static final class Player {
		SimGame game;
		Substitutes subs;
		LocalLink link;
		OrchestratedController controller;
		long lastBreak;
		int errors;
	}

	/** Lo que cambia durante una corrida. */
	private static final class Run implements SimGame.Veins {
		final VeinField field;
		SimServer server;
		long tick;
		Player turn;
		/** Puesto por un jugador o por una veta: ya no sortea. */
		final Set<BlockPos> artificial = new HashSet<>();
		final List<Map.Entry<BlockPos, BlockState>> pending = new ArrayList<>();
		final Set<BlockPos> promised = new HashSet<>();
		final Map<BlockPos, Ore> standing = new HashMap<>();
		final List<Ore> ores = new ArrayList<>();
		final Map<String, Long> blocks = new TreeMap<>();
		long premiums, missingVeinBlocks;

		Run(VeinField field) {
			this.field = field;
		}

		@Override
		public List<SimGame.Change> broken(BlockPos pos) {
			return List.of();
		}

		@Override
		public List<Loot.Drop> loot(BlockPos pos, BlockState was, List<Loot.Drop> normal) {
			if (!was.is(Blocks.STONE) || artificial.contains(pos)) return normal;
			VeinField.Vein vein = field.onBreak(pos.getX(), pos.getY(), pos.getZ(), (x, y, z) -> {
				BlockPos at = new BlockPos(x, y, z);
				return server.world.getBlockState(at).is(Blocks.STONE) && !artificial.contains(at) && !promised.contains(at);
			});
			if (vein == null) return normal;
			premiums++;
			missingVeinBlocks += vein.lost();
			for (VeinField.Cell c : vein.cells()) {
				BlockPos at = new BlockPos(c.x(), c.y(), c.z());
				promised.add(at);
				pending.add(Map.entry(at, SimWorld.parse(vein.block())));
			}
			return vein.place() ? List.of() : List.of(new Loot.Drop(vein.block(), vein.items()));
		}

		void changed(BlockPos pos, BlockState before, BlockState after) {
			if (after.isAir()) {
				if (before.isAir()) return;
				blocks.merge(before.typeHolder().getRegisteredName(), 1L, Long::sum);
				Ore ore = standing.remove(pos);
				if (ore != null) {
					ore.mined = tick;
					// El coste de un mineral: lo que pasó desde la rotura anterior de quien lo picó.
					ore.cost = tick - turn.lastBreak;
				}
				turn.lastBreak = tick;
			} else if (before.isAir()) {
				artificial.add(pos);
			}
		}

		/** Las vetas aparecen al tick siguiente de la rotura que las abre. */
		void grow() {
			for (var each : pending) {
				BlockPos pos = each.getKey();
				if (!server.world.getBlockState(pos).is(Blocks.STONE)) continue;
				artificial.add(pos);
				turn.game.external(pos, each.getValue());
				Ore ore = new Ore();
				ore.pos = pos;
				ore.type = each.getValue().typeHolder().getRegisteredName();
				ore.distance = Math.sqrt(turn.game.player().position().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos)));
				ore.appeared = tick;
				ores.add(ore);
				standing.put(pos, ore);
			}
			pending.clear();
			promised.clear();
		}
	}

	private static final class Config {
		final Map<String, Object> given;
		final Map<String, Object> used = new LinkedHashMap<>();

		Config(Map<String, Object> given) {
			this.given = given;
			given.forEach(used::put);
		}

		int number(String key, int fallback) {
			return (int) real(key, fallback);
		}

		double real(String key, double fallback) {
			Object value = given.get(key);
			double result = value == null ? fallback : ((Number) value).doubleValue();
			used.put(key, result);
			return result;
		}
	}

	@Override
	public MapResult run(long seed, Map<String, Object> config, Trace trace) {
		VanillaData.start();
		Config c = new Config(config);
		int sectorsX = c.number("sim.sectoresX", 2), sectorsZ = c.number("sim.sectoresZ", 2), height = c.number("sim.alto", 5);
		int count = c.number("sim.workers", 2), roundTrip = c.number("sim.idaVueltaTicks", 5), haste = c.number("sim.haste", 2);
		int efficiency = c.number("sim.eficiencia", 5), limit = c.number("sim.topeTicks", 100_000);
		int active = c.number("sim.activos", count), linkDelay = c.number("sim.orqRetrasoMs", 5);
		int emptyAt = c.number("sustituto.vaciarConLibres", 2);
		double routeSpeed = c.real("sustituto.rutaBloquesPorSegundo", 5.6), rate = c.real("sim.bloquesPorSegundo", 20);
		int width = 16 * sectorsX, depth = 16 * sectorsZ, top = FLOOR + height - 1;
		int[] min = {0, FLOOR, 0}, max = {width - 1, top, depth - 1};

		Run run = new Run(VeinField.of(seed, config));
		run.server = new SimServer(world(max));
		run.server.changed = (pos, states) -> run.changed(pos, states[0], states[1]);
		JsonObject extra = new JsonObject();
		extra.addProperty("maxBlocksPerSecond", rate);
		long[] dispatches = {0};
		Dispatcher.Options options = Dispatcher.Options.of(config);
		Dispatcher dispatcher = new Dispatcher(options, new Dispatcher.Project(1,
			new Plan.Box(new Plan.Position(0, FLOOR, 0), new Plan.Position(max[0], top, max[2])), height, 16, active, null,
			34_560, 34_560, extra), () -> run.tick * 50, line -> dispatches[0]++);
		LocalHub hub = new LocalHub(dispatcher, options, () -> run.tick * 50);

		List<Player> players = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			Player p = new Player();
			p.game = new SimGame(world(max), run.server, roundTrip, run, seed);
			// Sobre el terreno, en fila delante del área.
			p.game.place(0.5 + 3 * i % width, top + 1, -2.5 - 2 * (3 * i / width), 0, 0, 0, true, 0, 20, haste, 0);
			ItemStack pick = new ItemStack(Items.NETHERITE_PICKAXE);
			pick.enchant(Enchants.EFFICIENCY, efficiency);
			pick.set(DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
			p.game.inventory().setItem(0, pick);
			p.subs = new Substitutes(p.game, routeSpeed, emptyAt);
			dispatcher.addWorker(i + 1, "W" + (i + 1));
			p.link = hub.connect(i + 1, linkDelay);
			p.controller = new OrchestratedController(p.subs, p.link, () -> run.tick * 50_000_000L, Path.of("sim", "no-existe"));
			p.controller.start(p.subs);
			players.add(p);
		}

		Map<String, Long> states = new TreeMap<>(), lost = new TreeMap<>();
		dev.benchclient.core.Trace.enable(true);
		// Al repetir un mapa para grabarlo se anota también lo que cada worker decidió y por qué (docs/19 y 20).
		int[] deciding = {0};
		if (trace != null) dev.benchclient.core.Decisions.enable(line -> {
			line.addProperty("w", deciding[0]);
			trace.line(GSON.toJson(line));
		});
		try {
			while (!dispatcher.status().equals("completed")) {
				if (run.tick >= limit) {
					throw new IllegalStateException("tope de " + limit + " ticks sin verificar el área; rotos " + run.blocks
						+ "; estados " + states + where(players, run.server));
				}
				long tick = run.tick;
				hub.tick();
				for (Player p : players) p.game.begin(tick);
				run.turn = players.get(0);
				run.grow();
				// Quién va primero rota: ninguno se queda siempre con los objetos ni con las casillas.
				for (int i = 0; i < count; i++) {
					Player p = players.get((int) ((tick + i) % count));
					run.turn = p;
					p.subs.empty();
					if (trace != null) {
						deciding[0] = players.indexOf(p) + 1;
						dev.benchclient.core.Decisions.tick((int) tick);
					}
					dev.benchclient.core.Trace.begin();
					String state;
					try {
						p.controller.tick(p.subs);
					} catch (RuntimeException error) {
						throw new IllegalStateException("W" + (players.indexOf(p) + 1) + " en el tick " + tick + ": " + error.getMessage(), error);
					}
					Game.Keys keys = p.game.options();
					dev.benchclient.core.Trace.finish(keys.keyUp().isDown() || keys.keyDown().isDown() || keys.keyLeft().isDown()
						|| keys.keyRight().isDown() || p.subs.route().pathing());
					state = dev.benchclient.core.Trace.current().text();
					states.merge(state, 1L, Long::sum);
					p.game.move(p.subs.walk());
					if (trace != null) {
						var at = p.game.engine();
						trace.line(GSON.toJson(Map.of("t", tick, "w", players.indexOf(p) + 1, "do", state, "pos", new double[] {at.x, at.y, at.z})));
					}
				}
				for (var item : run.server.items.all()) if (item.age >= 5999) lost.merge(item.kind, (long) item.count, Long::sum);
				run.server.items.tick(null);
				for (int i = 0; i < count; i++) {
					Player p = players.get((int) ((tick + i) % count));
					run.turn = p;
					p.game.receive();
				}
				for (Player p : players) p.game.publish();
				run.tick++;
			}
		} finally {
			dev.benchclient.core.Trace.enable(false);
			dev.benchclient.core.Decisions.disable();
		}

		// Lo que quedó en el suelo al terminar también se perdió.
		for (var item : run.server.items.all()) lost.merge(item.kind, (long) item.count, Long::sum);
		List<MapResult.Ore> ores = run.ores.stream().map(o -> MapResult.Ore.at(o.pos.getX(), o.pos.getY(), o.pos.getZ(), o.type,
			min, max, o.distance, o.appeared, o.mined, o.cost)).toList();
		Map<String, Double> metrics = new LinkedHashMap<>();
		for (Player p : players) {
			add(metrics, "viajes", p.subs.trips);
			add(metrics, "sustituto: ruta recta (ticks)", p.subs.routedTicks);
			add(metrics, "sustituto: inventario vaciado (veces)", p.subs.emptied);
			add(metrics, "sustituto: inventario vaciado (montones)", p.subs.emptiedStacks);
			for (String key : new String[] {"recogidos", "puestos", "rechazos", "devueltos", "veta saltada"}) {
				add(metrics, key, p.game.counts.getOrDefault(key, 0));
			}
		}
		metrics.put("premios", (double) run.premiums);
		metrics.put("vetaRecortada", (double) run.missingVeinBlocks);
		metrics.put("repartos", (double) dispatches[0]);
		return new MapResult(run.tick, states, run.blocks, lost, ores, metrics, c.used);
	}

	/** Dónde está cada worker y qué bloques tiene al lado, en su vista y en el servidor cuando no coinciden. */
	private static String where(List<Player> players, SimServer server) {
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < players.size(); i++) {
			SimGame game = players.get(i).game;
			var at = game.player().blockPosition();
			text.append(String.format(java.util.Locale.ROOT, "; W%d en %.3f %.3f %.3f giro %.0f:", i + 1, game.engine().x, game.engine().y, game.engine().z,
				game.player().getYRot()));
			for (int dy = -1; dy <= 2; dy++)
				for (int dz = -1; dz <= 1; dz++)
					for (int dx = -1; dx <= 1; dx++) {
						BlockPos pos = at.offset(dx, dy, dz);
						BlockState seen = game.level().getBlockState(pos), real = server.world.getBlockState(pos);
						if (seen.isAir() && real.isAir() || dy == -1 && seen == real) continue;
						text.append(" ").append(pos.toShortString()).append(" ").append(seen.typeHolder().getRegisteredName().substring(10));
						if (seen != real) text.append("/servidor ").append(real.typeHolder().getRegisteredName().substring(10));
					}
		}
		return text.toString();
	}

	private static void add(Map<String, Double> metrics, String key, int value) {
		metrics.merge(key, (double) value, Double::sum);
	}

	/** Piedra natural hasta el techo del área, con margen para las paredes y el suelo; encima, aire. */
	private static SimWorld world(int[] max) {
		SimWorld world = new SimWorld(-MARGIN, FLOOR - MARGIN, -MARGIN, max[0] + MARGIN, max[1] + MARGIN, max[2] + MARGIN);
		BlockState stone = Blocks.STONE.defaultBlockState(), air = Blocks.AIR.defaultBlockState();
		for (int y = world.minY; y <= world.maxY; y++)
			for (int z = world.minZ; z <= world.maxZ; z++)
				for (int x = world.minX; x <= world.maxX; x++) world.set(new BlockPos(x, y, z), y <= max[1] ? stone : air);
		return world;
	}
}
