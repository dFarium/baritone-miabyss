package dev.benchclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.core.Ores;
import dev.benchclient.core.Pace;
import dev.benchclient.core.Params;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Walls;
import dev.benchclient.core.Worker;
import dev.benchclient.sim.tool.Recorded;
import dev.benchclient.simgame.VanillaData;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Corre en el simulador el primer sector de cada worker de una corrida grabada, con su código de verdad, y lo compara
 * con lo que pasó: `./gradlew simSector -Pcorrida=<carpeta> [-Pworker=W1]` (docs/22).
 */
public final class SectorSim {
	private static final int LIMIT = 20_000;

	/** Lo que se cuenta de un sector, igual en lo grabado y en lo simulado. */
	static final class Result {
		int ticks;
		int blocks;
		int ores;
		final Map<String, Integer> states = new TreeMap<>();
		/** Por tick: posición, estado y lo que se empezó a romper. */
		final List<String> trail = new ArrayList<>();
		final List<double[]> positions = new ArrayList<>();
		String error;
		Map<String, Integer> counts;
		/** Objetos que quedaron en el suelo. */
		int lost;
		/** Lo que tardó el bucle de ticks, sin montar el mundo. */
		long nanos;
	}

	/** La corrida leída una vez: se puede simular muchas veces, también desde varios hilos. */
	static final class Scenario {
		private final List<JsonObject> worker;
		private final List<JsonObject> server;
		private final String name;
		private final int start;
		private final int end;
		private final int[] box;
		private final JsonObject config;
		private final int roundTrip;
		private final Map<Integer, List<Object[]>> external = new HashMap<>();
		private final Map<BlockPos, List<SimGame.Change>> veins = new HashMap<>();
		private final List<SimGame.Change> before = new ArrayList<>();
		/** Vetas que asomaron antes de empezar: van antes que las roturas. */
		private final List<SimGame.Change> shown = new ArrayList<>();
		private final Map<BlockPos, BlockState> ores = new HashMap<>();
		/** Ticks del viaje hasta el sector, que el simulador aún no hace y quedan fuera de la comparación. */
		private final int travel;
		/** Los ticks en los que el worker trabajó en el sector: un depósito a medias los parte. */
		private final java.util.TreeSet<Integer> ticks = new java.util.TreeSet<>();
		/** El estado al terminar el tick anterior al primero. */
		private final JsonObject initial;

		Scenario(Path run, String name, int sector) {
			VanillaData.start();
			this.name = name;
			worker = Recorded.lines(run.resolve("grabacion-" + name + ".jsonl.gz"));
			server = Recorded.lines(run.resolve("grabacion-servidor.jsonl.gz"));
			roundTrip = roundTrip(worker);
			List<int[]> assigned = new ArrayList<>();
			JsonObject message = null;
			config = message(worker, "ConfigurationChanged");
			int found = -1, first = -1, last = -1, skipped = 0, current = -1;
			int[] mine = null, candidate = null;
			String task = null, state = null;
			boolean dug = false;
			for (JsonObject line : worker) {
				if (kind(line).equals("msg") && line.get("tipo").getAsString().equals("TaskAssigned")) {
					if (found == sector) break;
					candidate = six(line.getAsJsonObject("cuerpo").getAsJsonObject("body").getAsJsonObject("box"));
					dug = false;
					first = -1;
					skipped = 0;
					ticks.clear();
				}
				if (!kind(line).equals("t")) continue;
				if (line.has("tarea")) task = line.get("tarea").isJsonNull() ? null : line.get("tarea").getAsString();
				if (line.has("do")) state = line.get("do").getAsString();
				if (candidate == null || !"MineTask".equals(task)) continue;
				if (state.equals("mueve-sector") || state.equals("mueve-vuelta")) {
					if (first < 0) skipped++;
					continue;
				}
				int tick = line.get("t").getAsInt();
				if (first < 0) first = tick;
				ticks.add(tick);
				if (!dug && state.equals("mina-piedra")) {
					// Solo cuentan los encargos en los que se llegó a picar el sector.
					dug = true;
					found++;
				}
				if (found == sector && dug) mine = candidate;
			}
			if (found != sector) throw new IllegalArgumentException(name + " no tiene el sector " + sector);
			box = mine;
			start = ticks.first();
			end = ticks.last();
			travel = skipped;
			initial = stateBefore();
			events(gameTime(worker, start));
		}

		private static String kind(JsonObject line) {
			return line.get("k").getAsString();
		}

		private static JsonObject message(List<JsonObject> lines, String type) {
			for (JsonObject line : lines) {
				if (kind(line).equals("msg") && line.get("tipo").getAsString().equals(type)) {
					return line.getAsJsonObject("cuerpo").getAsJsonObject("body");
				}
			}
			throw new IllegalStateException("La grabación no tiene " + type);
		}

		private static int[] six(JsonObject box) {
			JsonObject min = box.getAsJsonObject("min"), max = box.getAsJsonObject("max");
			return new int[] {min.get("x").getAsInt(), min.get("y").getAsInt(), min.get("z").getAsInt(), max.get("x").getAsInt(),
				max.get("y").getAsInt(), max.get("z").getAsInt()};
		}

		private static long gameTime(List<JsonObject> lines, int tick) {
			for (JsonObject line : lines) {
				if (kind(line).equals("t") && line.get("t").getAsInt() == tick) return line.get("gt").getAsLong();
			}
			throw new IllegalStateException("Sin el tick " + tick);
		}

		private static int roundTrip(List<JsonObject> lines) {
			Map<Integer, Integer> sent = new HashMap<>();
			List<Integer> trips = new ArrayList<>();
			for (JsonObject line : lines) {
				if (!line.has("seq") || !(kind(line).equals("a") || kind(line).equals("ack"))) continue;
				int seq = line.get("seq").getAsInt(), tick = line.get("t").getAsInt();
				if (kind(line).equals("a")) sent.put(seq, tick);
				else if (sent.containsKey(seq)) trips.add(tick - sent.get(seq));
			}
			trips.sort(null);
			return trips.get(trips.size() / 2);
		}

		/** Lo que cambió el mundo sin que lo haga este worker, y qué vetas asomaron con cada rotura. */
		private void events(long startTime) {
			Map<Integer, Long> times = new HashMap<>();
			for (JsonObject line : server) if (kind(line).equals("tick")) times.put(line.get("t").getAsInt(), line.get("gt").getAsLong());
			record Broke(BlockPos pos, int tick) {
			}
			record Appeared(BlockPos pos, BlockState state, int tick) {
			}
			Map<BlockPos, Appeared> found = new java.util.LinkedHashMap<>();
			List<Broke> broken = new ArrayList<>();
			for (JsonObject line : server) {
				if (!kind(line).equals("b")) continue;
				int[] at = Recorded.block(line.get("p"));
				BlockPos pos = new BlockPos(at[0], at[1], at[2]);
				int tick = line.get("t").getAsInt();
				long time = times.getOrDefault(tick, startTime);
				BlockState to = SimWorld.parse(line.get("a").getAsString());
				String why = line.get("por").getAsString();
				if (why.equals("rotura")) broken.add(new Broke(pos, tick));
				if (why.equals("barrido") && Ores.ore(to.typeHolder().getRegisteredName())
						&& line.get("de").getAsString().equals("minecraft:stone")) {
					found.putIfAbsent(pos, new Appeared(pos, to, tick));
					ores.putIfAbsent(pos, to);
					continue;
				}
				boolean own = line.has("jug") && line.get("jug").getAsString().equals(name);
				// Lo suyo de antes ya está hecho al empezar; lo de después lo hará la simulación.
				if (own && time >= startTime) continue;
				if (time < startTime) before.add(new SimGame.Change(pos, to));
				else external.computeIfAbsent((int) (time - startTime), key -> new ArrayList<>()).add(new Object[] {pos, to});
			}
			// El barrido anota las vetas con atraso, así que la rotura que abrió cada casilla se deduce de lo que vio el
			// worker. Si el aviso le llegó solo (`servidor`), fue la última rotura vecina un viaje antes; si se enteró
			// al golpearla creyéndola piedra (`rechazo`), la primera rotura vecina suya anterior a ese golpe.
			Map<BlockPos, Integer> struck = new HashMap<>(), acted = new HashMap<>(), told = new HashMap<>();
			for (JsonObject line : worker) {
				if (kind(line).equals("a") && line.get("accion").getAsString().endsWith("destroy_block")) {
					int[] at = Recorded.block(line.get("p"));
					BlockPos pos = new BlockPos(at[0], at[1], at[2]);
					struck.putIfAbsent(pos, line.get("t").getAsInt());
					acted.put(pos, line.get("t").getAsInt());
				}
				if (kind(line).equals("b") && line.get("a").getAsString().contains("_ore") && line.get("por").getAsString().equals("servidor")) {
					int[] at = Recorded.block(line.get("p"));
					told.putIfAbsent(new BlockPos(at[0], at[1], at[2]), line.get("t").getAsInt());
				}
			}
			Map<Integer, Long> when = times;
			for (Appeared ore : found.values()) {
				List<Broke> around = broken.stream().filter(b -> b.tick <= ore.tick && b.pos.distManhattan(ore.pos) == 1).toList();
				Integer update = told.get(ore.pos);
				int deadline = update != null ? update - roundTrip : struck.getOrDefault(ore.pos, Integer.MAX_VALUE) - 1;
				java.util.Comparator<Broke> order = java.util.Comparator.comparingInt(b -> acted.get(b.pos));
				var own = around.stream().filter(b -> acted.getOrDefault(b.pos, Integer.MAX_VALUE) <= deadline);
				(update != null ? own.max(order) : own.min(order))
					.or(() -> around.stream().findFirst())
					// Sin vecina rota: es parte de una veta que abrió otra casilla.
					.or(() -> broken.stream().filter(b -> b.tick <= ore.tick && !b.pos.equals(ore.pos))
						.min(java.util.Comparator.comparingInt((Broke b) -> b.pos.distManhattan(ore.pos))
							.thenComparingInt(b -> -b.tick)))
					.ifPresent(trigger -> {
						if (when.getOrDefault(trigger.tick, startTime) < startTime) shown.add(new SimGame.Change(ore.pos, ore.state));
						else veins.computeIfAbsent(trigger.pos, key -> new ArrayList<>()).add(new SimGame.Change(ore.pos, ore.state));
					});
			}
		}

		private SimWorld world() {
			for (JsonObject line : server) {
				if (!kind(line).equals("region") || !line.get("fase").getAsString().equals("inicio")) continue;
				int[] min = Recorded.block(line.get("min")), max = Recorded.block(line.get("max"));
				SimWorld world = new SimWorld(min[0], min[1], min[2], max[0], max[1], max[2]);
				JsonArray palette = line.getAsJsonArray("pal");
				int x = min[0], y = min[1], z = min[2];
				for (JsonElement run : line.getAsJsonArray("rle")) {
					JsonArray pair = run.getAsJsonArray();
					BlockState state = SimWorld.parse(palette.get(pair.get(0).getAsInt()).getAsString());
					for (int i = pair.get(1).getAsInt(); i > 0; i--) {
						world.set(new BlockPos(x, y, z), state);
						if (++x > max[0]) {
							x = min[0];
							if (++z > max[2]) {
								z = min[2];
								y++;
							}
						}
					}
				}
				for (SimGame.Change change : shown) world.set(change.pos(), change.state());
				for (SimGame.Change change : before) world.set(change.pos(), change.state());
				return world;
			}
			throw new IllegalStateException("La grabación del servidor no tiene la región inicial");
		}

		/** El inventario tal como estaba al empezar. */
		private void equip(SimGame game) {
			var enchantments = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.ENCHANTMENT);
			Map<Integer, JsonObject> slots = new TreeMap<>();
			for (JsonObject line : worker) {
				if (kind(line).equals("inv") && line.get("t").getAsInt() < start) slots.put(line.get("casilla").getAsInt(), line);
			}
			slots.forEach((slot, line) -> {
				if (slot >= 36 || line.get("objeto").isJsonNull()) return;
				ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(line.get("objeto").getAsString())),
					line.get("n").getAsInt());
				if (line.has("encantamientos")) {
					line.getAsJsonObject("encantamientos").entrySet().forEach(entry -> stack.enchant(
						enchantments.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, Identifier.parse(entry.getKey()))),
						entry.getValue().getAsInt()));
				}
				// Los picos del banco son irrompibles.
				if (line.get("objeto").getAsString().endsWith("_pickaxe")) {
					stack.set(DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
				}
				game.inventory().setItem(slot, stack);
			});
		}

		/** El estado al terminar el tick anterior al primero. */
		private JsonObject stateBefore() {
			JsonObject now = new JsonObject();
			for (JsonObject line : worker) {
				if (kind(line).equals("t") && line.get("t").getAsInt() < start) {
					line.entrySet().forEach(entry -> now.add(entry.getKey(), entry.getValue()));
				}
			}
			return now;
		}

		Result real() {
			Result result = new Result();
			result.ticks = ticks.size();
			long from = gameTime(worker, start), to = gameTime(worker, end);
			Map<Integer, Long> times = new HashMap<>();
			for (JsonObject line : server) if (kind(line).equals("tick")) times.put(line.get("t").getAsInt(), line.get("gt").getAsLong());
			for (JsonObject line : server) {
				if (kind(line).equals("b") && line.get("por").getAsString().equals("rotura") && line.get("jug").getAsString().equals(name)) {
					long time = times.getOrDefault(line.get("t").getAsInt(), 0L);
					// El servidor apunta la rotura hasta un viaje de red después del último tick del worker.
					if (time < from || time > to + roundTrip + 1) continue;
					result.blocks++;
					if (Ores.ore(line.get("de").getAsString().replaceAll("\\[.*", ""))) result.ores++;
				}
			}
			JsonObject now = new JsonObject();
			Map<Integer, String> struck = new HashMap<>();
			for (JsonObject line : worker) {
				if (kind(line).equals("a") && line.get("accion").getAsString().equals("start_destroy_block")) {
					struck.put(line.get("t").getAsInt(), line.get("p").toString());
				}
			}
			for (JsonObject line : worker) {
				if (!kind(line).equals("t")) continue;
				line.entrySet().forEach(entry -> now.add(entry.getKey(), entry.getValue()));
				int tick = line.get("t").getAsInt();
				if (!ticks.contains(tick)) continue;
				String state = now.get("do").getAsString();
				result.states.merge(state, 1, Integer::sum);
				result.positions.add(Recorded.vector(now.get("pos")));
				result.trail.add(state + "|" + struck.getOrDefault(tick, "-"));
			}
			return result;
		}

		/** Una simulación completa. `seed`: el azar de los botines. */
		Result simulate(long seed, Params params) {
			SimWorld server = world();
			SimWorld client = world();
			SimGame game = new SimGame(client, server, roundTrip, new SimGame.Veins() {
				@Override
				public List<SimGame.Change> broken(BlockPos pos) {
					return veins.getOrDefault(pos, List.of());
				}

				@Override
				public BlockState hidden(BlockPos pos) {
					return ores.get(pos);
				}
			}, seed);
			game.params(params);
			equip(game);
			JsonObject now = initial;
			double[] pos = Recorded.vector(now.get("pos")), vel = Recorded.vector(now.get("vel"));
			int haste = 0;
			for (JsonElement effect : now.getAsJsonArray("efectos")) {
				if (effect.getAsJsonObject().get("id").getAsString().equals("minecraft:haste")) {
					haste = effect.getAsJsonObject().get("nivel").getAsInt();
				}
			}
			game.place(pos[0], pos[1], pos[2], vel[0], vel[1], vel[2], now.get("suelo").getAsBoolean(), now.get("yaw").getAsFloat(),
				now.get("comida").getAsInt(), haste, now.get("mano").getAsInt());

			Result result = new Result();
			boolean[] done = {false};
			MineTask mine = sector(game, client, done);
			Worker tasks = new Worker();
			tasks.add(mine);
			Trace.enable(true);
			long began = System.nanoTime();
			try {
				for (int tick = start; tick < start + LIMIT; tick++) {
					game.begin(tick);
					for (Object[] event : external.getOrDefault(tick - start, List.of())) {
						game.external((BlockPos) event[0], (BlockState) event[1]);
					}
					Trace.begin();
					tasks.observe();
					tasks.tick();
					Game.Keys keys = game.options();
					Trace.finish(keys.keyUp().isDown() || keys.keyDown().isDown() || keys.keyLeft().isDown() || keys.keyRight().isDown()
						|| game.route().pathing());
					String state = Trace.current().text();
					game.end();
					result.ticks++;
					result.states.merge(state, 1, Integer::sum);
					result.positions.add(new double[] {game.engine().x, game.engine().y, game.engine().z});
					BlockPos struck = game.started();
					result.trail.add(state + "|" + (struck == null ? "-" : "[" + struck.getX() + "," + struck.getY() + "," + struck.getZ() + "]"));
					if (done[0]) break;
				}
				if (!done[0]) result.error = "no terminó en " + LIMIT + " ticks";
			} catch (RuntimeException error) {
				result.error = error.getMessage();
				if (Boolean.getBoolean("traza")) error.printStackTrace();
			} finally {
				Trace.enable(false);
				result.nanos = System.nanoTime() - began;
			}
			result.blocks = game.counts.getOrDefault("rotos", 0);
			result.ores = game.counts.getOrDefault("minerales", 0);
			result.counts = game.counts;
			result.lost = game.onGround();
			return result;
		}

		private MineTask sector(SimGame game, SimWorld world, boolean[] done) {
			int[] project = six(config.getAsJsonObject("box"));
			List<Walls.Cube> openings = new ArrayList<>();
			for (JsonElement entry : config.getAsJsonArray("openings")) {
				int[] o = six(entry.getAsJsonObject());
				openings.add(new Walls.Cube(o[0], o[1], o[2], o[3], o[4], o[5]));
			}
			return SectorSim.sector(game, world, new Area(box[0], box[1], box[2], box[3], box[4], box[5]),
				new Area(project[0], project[1], project[2], project[3], project[4], project[5]), openings,
				config.get("maxBlocksPerSecond").getAsDouble(), config.get("stoneReached").getAsBoolean(),
				config.get("repairWalls").getAsBoolean(), done);
		}

		/** El detalle de una semilla contra lo grabado. */
		String report(Result real, Result sim) {
			StringBuilder text = new StringBuilder("\n### Sector " + name + " (ticks " + start + "–" + end + ", " + ticks.size() + " de trabajo, ida y vuelta " + roundTrip
				+ (travel > 0 ? ", sin los " + travel + " ticks de viaje hasta el sector" : "") + ")\n\n| medida | real | simulado | diferencia |\n|---|---|---|---|\n");
			row(text, "ticks", real.ticks, sim.ticks);
			row(text, "bloques", real.blocks, sim.blocks);
			row(text, "minerales", real.ores, sim.ores);
			Map<String, Integer> states = new TreeMap<>(real.states);
			sim.states.keySet().forEach(state -> states.putIfAbsent(state, 0));
			states.keySet().stream().sorted((a, b) -> real.states.getOrDefault(b, 0) - real.states.getOrDefault(a, 0))
				.forEach(state -> row(text, "`" + state + "`" + (real.states.getOrDefault(state, 0) * 20 > real.ticks
					|| sim.states.getOrDefault(state, 0) * 20 > sim.ticks ? " *" : ""),
					real.states.getOrDefault(state, 0), sim.states.getOrDefault(state, 0)));
			text.append("\n`*`: pesa más de un 5 % del total. Del simulado: ").append(sim.counts)
				.append(sim.error == null ? "" : ". **Falló**: " + sim.error).append(".\n");
			divergence(text, real, sim);
			if (Boolean.getBoolean("traza")) {
				text.append("real: ").append(runs(real)).append("\nsim: ").append(runs(sim)).append('\n');
			}
			return text.toString();
		}

		private String runs(Result result) {
			StringBuilder text = new StringBuilder();
			String last = null;
			int from = 0;
			for (int i = 0; i <= result.trail.size(); i++) {
				String state = i < result.trail.size() ? result.trail.get(i).split("\\|")[0] : null;
				if (last != null && !last.equals(state)) {
					if (!last.startsWith("mina")) {
						double[] p = result.positions.get(from);
						text.append(String.format(Locale.ROOT, "%d:%s×%d(%.1f,%.1f,%.1f) ", start + from, last, i - from, p[0], p[1], p[2]));
					}
					from = i;
				}
				last = state;
			}
			return text.toString();
		}

		private static void row(StringBuilder text, String name, int real, int sim) {
			text.append("| ").append(name).append(" | ").append(real).append(" | ").append(sim).append(" | ")
				.append(real == 0 ? "-" : String.format(Locale.ROOT, "%+.1f %%", 100.0 * (sim - real) / real)).append(" |\n");
		}

		private void divergence(StringBuilder text, Result real, Result sim) {
			int shared = Math.min(real.trail.size(), sim.trail.size());
			int position = -1, struck = -1, state = -1;
			for (int i = 0; i < shared; i++) {
				String[] a = real.trail.get(i).split("\\|"), b = sim.trail.get(i).split("\\|");
				double[] p = real.positions.get(i), q = sim.positions.get(i);
				if (position < 0 && Math.hypot(Math.hypot(p[0] - q[0], p[1] - q[1]), p[2] - q[2]) > 0.05) position = i;
				if (struck < 0 && !a[1].equals(b[1])) struck = i;
				if (state < 0 && !a[0].equals(b[0])) state = i;
			}
			text.append("\nPrimera divergencia: ");
			for (var each : List.of(Map.entry("bloque golpeado", struck), Map.entry("posición (> 0,05)", position), Map.entry("estado", state))) {
				int i = each.getValue();
				if (i < 0) {
					text.append(each.getKey()).append(": ninguna; ");
					continue;
				}
				text.append(each.getKey()).append(" en t=").append(start + i).append(" (real ").append(real.trail.get(i)).append(' ')
					.append(java.util.Arrays.toString(real.positions.get(i))).append(", simulado ").append(sim.trail.get(i))
					.append(String.format(Locale.ROOT, " [%.3f, %.3f, %.3f]); ", sim.positions.get(i)[0], sim.positions.get(i)[1],
						sim.positions.get(i)[2]));
			}
			text.append('\n');
		}
	}

	/** El sector, armado como lo arma `OrchestratedController.begin` cuando entra por un pozo. */
	static MineTask sector(SimGame game, SimWorld world, Area area, Area team, List<Walls.Cube> openings, double rate,
			boolean stoneReached, boolean repair, boolean[] done) {
		int width = game.params().integer("OrchestratedController.LANE_WIDTH");
		LanePlan.Slice pit = LanePlan.single(area, width, 1, true);
		Game.Body player = game.player();
		// Desde fuera y a su altura (el sector vecino ya está abierto) se entra por un lado; sin la inundación que usa el
		// juego para descartar los lados a los que no se llega.
		OrchestratedController.Side side = null;
		if (player.getY() <= area.maxY() + 0.5 && !(player.getX() >= area.minX() && player.getX() < area.maxX() + 1
				&& player.getZ() >= area.minZ() && player.getZ() < area.maxZ() + 1)) {
			side = OrchestratedController.sides(area, width).stream()
				.filter(each -> world.getBlockState(BlockPos.containing(each.x(), area.minY(), each.z())).isAir())
				.min(java.util.Comparator.comparingDouble(each -> Math.hypot(each.x() - player.getX(), each.z() - player.getZ())))
				.orElse(null);
		}
		LanePlan.Slice slice = side == null ? pit : LanePlan.single(area, width, side.forward(), side.leftToRight());
		int rock = area.maxY();
		while (rock >= area.minY() && world.getBlockState(BlockPos.containing(pit.entryX(), rock, pit.entryZ()))
			.getCollisionShape(world, BlockPos.containing(pit.entryX(), rock, pit.entryZ())).isEmpty()) rock--;
		LaneController lanes = new LaneController(game.params(), area, List.of(slice), team, 1, 0, index -> {}, index -> {}, index -> {});
		Pace pace = new Pace();
		lanes.assigned(false, () -> pace.allow(rate, game.nanoTime()));
		lanes.wantsStone(() -> !stoneReached);
		if (repair) {
			lanes.walls(new Walls(new Walls.Cube(area.minX(), area.minY(), area.minZ(), area.maxX(), area.maxY(), area.maxZ()),
				new Walls.Cube(team.minX(), team.minY(), team.minZ(), team.maxX(), team.maxY(), team.maxZ()), openings));
		}
		MineTask mine = new MineTask(game, lanes);
		Integer fall = rock < area.maxY() ? area.maxY() - area.minY() + 1 : null;
		if (side != null) mine.startAt(side.x(), area.minY(), side.z(), null);
		else mine.startAt(pit.entryX(), rock + 1, pit.entryZ(), fall);
		lanes.openings(List.of());
		lanes.accesses(openings.stream().filter(a -> a.maxY() >= area.minY() && a.minY() <= area.maxY()
			&& a.maxX() >= area.minX() - 2 && a.minX() <= area.maxX() + 2 && a.maxZ() >= area.minZ() - 2
			&& a.minZ() <= area.maxZ() + 2).toList());
		lanes.afterSector(() -> done[0] = true);
		return mine;
	}

	private SectorSim() {
	}

	/** Los valores de una medida en cada semilla, contra el de la grabación. */
	private static String spread(Result real, List<Result> runs) {
		StringBuilder text = new StringBuilder("| medida | mín | p10 | mediana | p90 | máx | real | percentil de la real |\n|---|---|---|---|---|---|---|---|\n");
		java.util.Set<String> states = new java.util.TreeSet<>(real.states.keySet());
		runs.forEach(run -> states.addAll(run.states.keySet()));
		line(text, "ticks", real.ticks, runs, run -> run.ticks);
		line(text, "bloques", real.blocks, runs, run -> run.blocks);
		line(text, "minerales", real.ores, runs, run -> run.ores);
		line(text, "objetos en el suelo", -1, runs, run -> run.lost);
		states.forEach(state -> line(text, "`" + state + "`", real.states.getOrDefault(state, 0), runs,
			run -> run.states.getOrDefault(state, 0)));
		return text.toString();
	}

	private static void line(StringBuilder text, String name, int real, List<Result> runs, java.util.function.ToIntFunction<Result> value) {
		int[] all = runs.stream().mapToInt(value).sorted().toArray();
		text.append("| ").append(name);
		for (double at : new double[] {0, 0.1, 0.5, 0.9, 1}) text.append(" | ").append(all[(int) Math.round(at * (all.length - 1))]);
		if (real < 0) text.append(" | - | - |\n");
		else {
			long below = java.util.Arrays.stream(all).filter(v -> v < real).count();
			long equal = java.util.Arrays.stream(all).filter(v -> v == real).count();
			text.append(" | ").append(real).append(" | ").append(Math.round(100.0 * (below + equal / 2.0) / all.length)).append(" |\n");
		}
	}

	private static void add(Result into, Result more) {
		into.ticks += more.ticks;
		into.blocks += more.blocks;
		into.ores += more.ores;
		into.lost += more.lost;
		more.states.forEach((state, n) -> into.states.merge(state, n, Integer::sum));
	}

	/** Argumentos `clave=valor`: corrida, worker, sector (0, 1…), semillas, parametros. Varios se separan con comas. */
	public static void main(String[] args) throws java.io.IOException {
		Map<String, String> options = new HashMap<>();
		for (String arg : args) {
			int equals = arg.indexOf('=');
			options.put(arg.substring(0, equals), arg.substring(equals + 1));
		}
		PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
		Params params = !options.containsKey("parametros") ? Params.DEFAULT : Params.parse(com.google.gson.JsonParser
			.parseString(java.nio.file.Files.readString(Path.of(options.get("parametros")))).getAsJsonObject(), true);
		int seeds = Integer.parseInt(options.getOrDefault("semillas", "20"));
		Result realSum = new Result();
		List<Result> sums = new ArrayList<>();
		for (int i = 0; i < seeds; i++) sums.add(new Result());
		List<String> failed = new ArrayList<>();
		boolean[] broken = new boolean[seeds];
		long ticks = 0, nanos = 0;
		for (String sector : options.getOrDefault("sector", "0").split(",")) {
			for (String worker : options.getOrDefault("worker", "W1,W2").split(",")) {
				Scenario scenario = new Scenario(Path.of(options.get("corrida")), worker, Integer.parseInt(sector));
				Result real = scenario.real();
				List<Result> runs = new ArrayList<>();
				for (int seed = 1; seed <= seeds; seed++) runs.add(scenario.simulate(seed, params));
				out.print(scenario.report(real, runs.get(0)));
				if (sector.equals("0")) out.print(TripSim.report(Path.of(options.get("corrida")), worker, scenario.roundTrip));
				long errors = runs.stream().filter(run -> run.error != null).count();
				if (errors > 0) {
					failed.add(worker + " sector " + sector + " (" + errors + " de " + seeds + " semillas; la primera: "
						+ runs.stream().filter(run -> run.error != null).findFirst().get().error + ")");
				}
				for (Result run : runs) {
					ticks += run.ticks;
					nanos += run.nanos;
				}
				out.printf("%n%d semillas, %d fallidas:%n%n%s", seeds, errors, spread(real, runs));
				add(realSum, real);
				for (int i = 0; i < seeds; i++) {
					add(sums.get(i), runs.get(i));
					broken[i] |= runs.get(i).error != null;
				}
			}
		}
		// Una semilla que falla en algún sector no entra en la suma: falsearía el total.
		List<Result> whole = new ArrayList<>();
		for (int i = 0; i < seeds; i++) if (!broken[i]) whole.add(sums.get(i));
		out.print("\n### Suma de todos los sectores (" + whole.size() + " semillas enteras)\n\n"
			+ (whole.isEmpty() ? "ninguna\n" : spread(realSum, whole)));
		if (!failed.isEmpty()) out.println("\nFallos: " + failed);
		out.println("\nParámetros cambiados: " + (params == Params.DEFAULT ? "ninguno" : options.get("parametros")));
		out.printf(Locale.ROOT, "%.0f ticks/s en un hilo.%n", ticks / (nanos / 1e9));
	}
}
