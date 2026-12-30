package dev.benchclient;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dev.benchclient.core.Params;
import dev.benchclient.sim.batch.MapResult;
import dev.benchclient.sim.batch.Simulation;
import dev.benchclient.sim.dispatch.Dispatcher;
import dev.benchclient.sim.dispatch.LocalHub;
import dev.benchclient.sim.dispatch.LocalLink;
import dev.benchclient.sim.dispatch.Plan;
import dev.benchclient.sim.ore.VeinField;
import dev.benchclient.simgame.body.Hunger;
import dev.benchclient.simgame.Loot;
import dev.benchclient.simgame.VanillaData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * La corrida entera: N workers con su `OrchestratedController` de verdad sobre un mismo mundo, hablando con el reparto
 * en memoria, por turnos dentro del tick. Sin mobs, pero el monitor de amenazas corre igual.
 *
 * <p>Claves de configuración (con su valor por defecto en `used`): `sim.*`, `vetas.*`, `orq.*` y `worker.*` (los de
 * {@link Params}). Por defecto equivale a la corrida estándar `2026-12-30-02-29-15` (docs/21).
 */
public final class FullSim implements Simulation {
	/** El suelo del área. */
	private static final int FLOOR = 40;
	private static final Gson GSON = new Gson();

	private static final class Enchants {
		private static final net.minecraft.core.HolderLookup.RegistryLookup<Enchantment> ALL = VanillaRegistries.createWorldLookup()
			.lookupOrThrow(Registries.ENCHANTMENT);
		static final net.minecraft.core.Holder<Enchantment> EFFICIENCY = ALL.getOrThrow(Enchantments.EFFICIENCY);
		static final net.minecraft.core.Holder<Enchantment> SILK = ALL.getOrThrow(Enchantments.SILK_TOUCH);
		static final net.minecraft.core.Holder<Enchantment> FORTUNE = ALL.getOrThrow(Enchantments.FORTUNE);
		static final net.minecraft.core.Holder<Enchantment> UNBREAKING = ALL.getOrThrow(Enchantments.UNBREAKING);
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
		LocalLink link;
		OrchestratedController controller;
		long lastBreak;
		/** Ticks seguidos esperando. */
		int quiet;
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
		int count = c.number("sim.workers", 2), roundTrip = c.number("sim.idaVueltaTicks", 5);
		// Entre que entra el primero y se abre el proyecto pasan unos ticks: medido en 14 partidas.
		int start = c.number("sim.arranque", 72);
		int limit = c.number("sim.topeTicks", 100_000), quietTicks = c.number("sim.quietoTicks", 220);
		int active = c.number("sim.activos", count), linkDelay = c.number("sim.orqRetrasoMs", 5);
		double rate = c.real("sim.bloquesPorSegundo", 20);
		int stoneQuota = c.number("sim.cuota", 1500), cobbleQuota = c.number("sim.cuotaCobble", 1500);
		boolean walls = c.number("sim.paredes", 1) != 0;
		int width = 16 * sectorsX, depth = 16 * sectorsZ, top = FLOOR + height - 1;
		int[] min = {0, FLOOR, 0}, max = {width - 1, top, depth - 1};

		Kit kit = Kit.of(c);
		SimSite site = new SimSite(min, max, new SimSite.Options(c.number("sim.deposito", 3), stoneQuota > 0 || cobbleQuota > 0,
			c.number("sim.compactar", 1) != 0, kit.spares >= 0, kit.potions >= 0, kit.food >= 0, c.number("sim.seguro", 1) != 0,
			count, c.number("sim.cuenca", 20)));
		Params params = params(config);

		Run run = new Run(VeinField.of(seed, config));
		run.server = new SimServer(site.world());
		run.server.changed = (pos, states) -> run.changed(pos, states[0], states[1]);
		JsonObject extra = new JsonObject();
		extra.addProperty("maxBlocksPerSecond", rate);
		extra.addProperty("repairWalls", walls);
		extra.add("storage", site.storage);
		extra.add("openings", site.openings);
		long[] dispatches = {0};
		Dispatcher.Options options = Dispatcher.Options.of(config);
		Dispatcher dispatcher = new Dispatcher(options, new Dispatcher.Project(1,
			new Plan.Box(new Plan.Position(0, FLOOR, 0), new Plan.Position(max[0], top, max[2])), height, 16, active, null,
			// Sin cuota, la de la API.
			stoneQuota > 0 ? stoneQuota : 34_560, cobbleQuota > 0 ? cobbleQuota : 34_560, extra), () -> run.tick * 50,
			line -> dispatches[0]++);
		LocalHub hub = new LocalHub(dispatcher, options, () -> run.tick * 50);

		List<Player> players = new ArrayList<>();
		SimStorage storage = null;
		for (int i = 0; i < count; i++) {
			Player p = new Player();
			p.game = new SimGame(site.world(), run.server, roundTrip, run, seed);
			if (storage == null) storage = p.game.storage();
			else p.game.share(storage);
			p.game.params(params);
			// En las esquinas del área, arriba, como los pone el banco.
			kit.give(p.game, "W" + (i + 1), i % 2 == 0 ? 2.5 : width - 2.5, top + 1, i % 4 < 2 ? 1.5 : depth - 1.5, limit);
			dispatcher.addWorker(i + 1, "W" + (i + 1));
			p.link = hub.connect(i + 1, linkDelay);
			p.controller = new OrchestratedController(p.game, p.link, () -> run.tick * 50_000_000L, Path.of("sim", "no-existe"));
			p.controller.start(p.game);
			players.add(p);
		}
		if (storage != null) kit.stock(site, storage);

		Map<String, Long> states = new TreeMap<>(), lost = new TreeMap<>();
		Map<String, Double> metrics = new LinkedHashMap<>();
		for (String key : new String[] {"viajes", "guardados en mochilas", "tandas sacadas de mochilas", "cambios de pico", "comidas", "bebidas",
			"recogidos", "puestos", "rechazos", "devueltos", "tirados", "quemados", "puestas rechazadas", "puertas", "veta saltada"}) {
			metrics.put(key, 0.0);
		}
		long verified = -1;
		dev.benchclient.core.Trace.enable(true);
		// Al repetir un mapa para grabarlo se anota también lo que cada worker decidió y por qué (docs/19 y 20).
		int[] deciding = {0};
		if (trace != null) dev.benchclient.core.Decisions.enable(line -> {
			line.addProperty("w", deciding[0]);
			trace.line(GSON.toJson(line));
		});
		try {
			while (true) {
				if (verified < 0 && dispatcher.status().equals("completed")) verified = run.tick;
				// Verificada el área aún queda entregar lo que se lleva y refugiarse.
				if (verified >= 0 && (quietTicks == 0 || players.stream().allMatch(p -> p.quiet >= quietTicks))) break;
				if (run.tick >= limit) {
					throw new IllegalStateException("tope de " + limit + " ticks " + (verified < 0 ? "sin verificar el área" : "sin terminar de entregar")
						+ "; rotos " + run.blocks + "; estados " + states + where(players, run.server));
				}
				long tick = run.tick;
				if (tick >= start) hub.tick();
				for (Player p : players) p.game.begin(tick);
				run.turn = players.get(0);
				run.grow();
				// Quién va primero rota: ninguno se queda siempre con los objetos ni con las casillas.
				for (int i = 0; i < count; i++) {
					int index = (int) ((tick + i) % count);
					Player p = players.get(index);
					run.turn = p;
					if (trace != null) {
						deciding[0] = index + 1;
						dev.benchclient.core.Decisions.tick((int) tick);
					}
					dev.benchclient.core.Trace.begin();
					JsonObject note = new JsonObject();
					try {
						p.controller.tick(p.game);
						p.controller.annotate(note);
					} catch (RuntimeException error) {
						throw new IllegalStateException("W" + (index + 1) + " en el tick " + tick + ": " + error.getMessage()
							+ where(players, run.server), error);
					}
					count(metrics, note);
					Game.Keys keys = p.game.options();
					dev.benchclient.core.Trace.finish(keys.keyUp().isDown() || keys.keyDown().isDown() || keys.keyLeft().isDown()
						|| keys.keyRight().isDown() || p.game.route().pathing());
					String state = dev.benchclient.core.Trace.current().text();
					states.merge(state, 1L, Long::sum);
					p.quiet = state.startsWith("espera-") ? p.quiet + 1 : 0;
					p.game.move(false);
					if (trace != null) {
						var at = p.game.engine();
						trace.line(GSON.toJson(Map.of("t", tick, "w", index + 1, "do", state, "pos", new double[] {at.x, at.y, at.z})));
					}
				}
				for (var item : run.server.items.all()) if (item.age >= 5999) lost.merge(item.kind, (long) item.count, Long::sum);
				run.server.items.tick(null);
				players.getFirst().game.vitals().burnItems(run.server.items);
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
		for (var item : run.server.items.all()) if (item.count > 0) lost.merge(item.kind, (long) item.count, Long::sum);
		List<MapResult.Ore> ores = run.ores.stream().map(o -> MapResult.Ore.at(o.pos.getX(), o.pos.getY(), o.pos.getZ(), o.type,
			min, max, o.distance, o.appeared, o.mined, o.cost)).toList();
		for (Player p : players) {
			for (String key : new String[] {"comidas", "bebidas", "recogidos", "puestos", "rechazos", "devueltos", "tirados", "quemados",
				"puestas rechazadas", "puertas", "veta saltada"}) {
				metrics.merge(key, (double) p.game.counts.getOrDefault(key, 0), Double::sum);
			}
		}
		metrics.put("ticksHastaVerificar", (double) verified);
		metrics.put("premios", (double) run.premiums);
		metrics.put("vetaRecortada", (double) run.missingVeinBlocks);
		metrics.put("repartos", (double) dispatches[0]);
		return new MapResult(run.tick, states, run.blocks, lost, ores, metrics, c.used);
	}

	/** Lo que el worker anota en el tick, como lo cuenta el banco. */
	private static void count(Map<String, Double> metrics, JsonObject note) {
		JsonObject deposit = note.getAsJsonObject("deposit");
		if (deposit == null) return;
		if (deposit.has("reason")) metrics.merge("viajes", 1.0, Double::sum);
		if (deposit.has("packed")) metrics.merge("guardados en mochilas", 1.0, Double::sum);
		if (deposit.has("unpacked")) metrics.merge("tandas sacadas de mochilas", 1.0, Double::sum);
		if (deposit.has("picks")) metrics.merge("cambios de pico", deposit.get("picks").getAsDouble(), Double::sum);
	}

	/** Los `worker.*` de la configuración, con las reglas de {@link Params}. */
	private static Params params(Map<String, Object> config) {
		JsonObject changed = new JsonObject();
		config.forEach((key, value) -> {
			if (!key.startsWith("worker.")) return;
			if (value instanceof Number number) changed.addProperty(key.substring(7), number.doubleValue());
			else changed.addProperty(key.substring(7), value.toString());
		});
		return changed.size() == 0 ? Params.DEFAULT : Params.parse(changed, true);
	}

	/** El equipo con que empieza cada worker y lo que hay en los cofres. `-1`: sin ese cofre. */
	private record Kit(int picks, int efficiency, int haste, int packs, int spares, int potions, int food, int startFood,
			int startBread, int slot, long seed) {
		/** Durabilidad de un pico de netherite; el daño inicial y el de las trampas salen de `bench/src/picks.ts`. */
		private static final int DURABILITY = 2031;

		static Kit of(Config c) {
			int potions = c.number("sim.pociones", -1);
			return new Kit(c.number("sim.picos", 2), c.number("sim.eficiencia", 5), c.number("sim.haste", 2), c.number("sim.mochilas", 4),
				c.number("sim.recambio", -1), potions, c.number("sim.comida", 640), c.number("sim.comidaInicial", 10),
				c.number("sim.panInicial", 0), c.number("sim.casilla", 1), 0);
		}

		private ItemStack pick(int type, int damage) {
			ItemStack pick = new ItemStack(Items.NETHERITE_PICKAXE);
			pick.enchant(Enchants.EFFICIENCY, efficiency);
			if (picks == 2) {
				if (type == 0) pick.enchant(Enchants.SILK, 1);
				else pick.enchant(Enchants.FORTUNE, 3);
			}
			// Con recambio los picos se gastan.
			if (spares < 0) pick.set(DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
			else {
				pick.enchant(Enchants.UNBREAKING, 3);
				pick.setDamageValue(damage);
			}
			return pick;
		}

		private static ItemStack potion(int amplifier) {
			ItemStack potion = new ItemStack(Items.POTION);
			potion.set(DataComponents.POTION_CONTENTS, new PotionContents(Optional.empty(), Optional.empty(),
				List.of(new MobEffectInstance(MobEffects.HASTE, 3600, amplifier)), Optional.empty()));
			return potion;
		}

		void give(SimGame game, String name, double x, double y, double z, int limit) {
			var inventory = game.inventory();
			for (int type = 0; type < picks; type++) {
				inventory.setItem(type, pick(type, DURABILITY - (type == 0 ? spares > 0 ? 360 : 230 : spares > 0 ? 206 : 130)));
			}
			if (potions > 0) inventory.setItem(2, potion(1));
			if (startBread > 0) inventory.setItem(8, new ItemStack(Items.BREAD, startBread));
			for (int i = 0; i < packs; i++) inventory.setItem(27 + i, dev.benchclient.simgame.container.Items.pack(name + "-" + (i + 1)));
			boolean hungry = food >= 0;
			game.place(x, y, z, 0, -0.0784, 0, true, 0, hungry ? startFood : 20, 0, slot);
			// Sin cofre de pociones, la prisa es permanente.
			if (potions < 0 && haste > 0) game.vitals().effect("minecraft:haste", haste - 1, 2 * limit);
			if (hungry) game.vitals().hunger(0, 0, Hunger.Difficulty.EASY);
			if (spares >= 0) game.vitals().wear(game.player().getUUID().getLeastSignificantBits() * 31 + name.hashCode());
		}

		void stock(SimSite site, SimStorage storage) {
			var server = storage.server;
			for (BlockPos chest : site.chests) server.chest(chest, 54);
			if (site.table != null) server.table(site.table.chest());
			if (site.tools != null) {
				var chest = server.chest(site.tools.chest(), 27);
				int next = 0;
				// Primero las trampas, para que un descuido las tome.
				for (int type = 0; type < picks; type++)
					for (int i = 0; i < Math.max(1, spares); i++) chest.setItem(next++, pick(type, DURABILITY - 162));
				for (int type = 0; type < picks; type++)
					for (int i = 0; i < spares; i++) chest.setItem(next++, pick(type, 0));
			}
			if (site.potions != null) {
				var chest = server.chest(site.potions.chest(), 27);
				chest.setItem(0, potion(0));
				for (int i = 1; i <= potions; i++) chest.setItem(i, potion(1));
			}
			if (site.food != null) {
				var chest = server.chest(site.food.chest(), 27);
				chest.setItem(0, new ItemStack(Items.ROTTEN_FLESH, 8));
				for (int i = 0; 64 * i < food; i++) chest.setItem(i + 1, new ItemStack(Items.BREAD, Math.min(64, food - 64 * i)));
			}
		}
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
}
