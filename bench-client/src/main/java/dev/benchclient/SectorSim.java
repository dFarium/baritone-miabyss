package dev.benchclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.core.Ores;
import dev.benchclient.core.Pace;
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
	private static final int SEEDS = 20;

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
		private final Map<BlockPos, BlockState> ores = new HashMap<>();
		/** Ticks del viaje hasta el sector, que el simulador aún no hace y quedan fuera de la comparación. */
		private final int travel;
		/** El estado al terminar el tick anterior al primero. */
		private final JsonObject initial;

		Scenario(Path run, String name) {
			VanillaData.start();
			this.name = name;
			worker = Recorded.lines(run.resolve("grabacion-" + name + ".jsonl.gz"));
			server = Recorded.lines(run.resolve("grabacion-servidor.jsonl.gz"));
			box = box(worker);
			config = message(worker, "ConfigurationChanged");
			roundTrip = roundTrip(worker);
			int first = -1, last = -1;
			String task = null;
			for (JsonObject line : worker) {
				if (!kind(line).equals("t")) continue;
				if (line.has("tarea")) task = line.get("tarea").isJsonNull() ? null : line.get("tarea").getAsString();
				int tick = line.get("t").getAsInt();
				if (first < 0 && "MineTask".equals(task)) first = tick;
				if (first >= 0 && !"MineTask".equals(task)) {
					last = tick - 1;
					break;
				}
			}
			int ready = first, moving = 0;
			String state = null;
			for (JsonObject line : worker) {
				if (!kind(line).equals("t")) continue;
				if (line.has("do")) state = line.get("do").getAsString();
				int tick = line.get("t").getAsInt();
				if (tick < first) continue;
				if (!"mueve-sector".equals(state)) break;
				ready = tick + 1;
				moving++;
			}
			start = ready;
			travel = moving;
			end = last;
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

		private static int[] box(List<JsonObject> lines) {
			JsonObject box = message(lines, "TaskAssigned").getAsJsonObject("box");
			return six(box);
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
				if (own) continue;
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
					.ifPresent(trigger -> veins.computeIfAbsent(trigger.pos, key -> new ArrayList<>())
						.add(new SimGame.Change(ore.pos, ore.state)));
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
			result.ticks = end - start + 1;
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
				if (tick < start || tick > end) continue;
				String state = now.get("do").getAsString();
				result.states.merge(state, 1, Integer::sum);
				result.positions.add(Recorded.vector(now.get("pos")));
				result.trail.add(state + "|" + struck.getOrDefault(tick, "-"));
			}
			return result;
		}

		/** Una simulación completa. `seed`: el azar de los botines. */
		Result simulate(long seed) {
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

		String report() {
			Result real = real();
			Result sim = simulate(1);
			StringBuilder text = new StringBuilder("\n### Sector " + name + " (ticks " + start + "–" + end + ", ida y vuelta " + roundTrip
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
		LanePlan.Slice pit = LanePlan.single(area, 3, 1, true);
		int rock = area.maxY();
		while (rock >= area.minY() && world.getBlockState(BlockPos.containing(pit.entryX(), rock, pit.entryZ()))
			.getCollisionShape(world, BlockPos.containing(pit.entryX(), rock, pit.entryZ())).isEmpty()) rock--;
		LaneController lanes = new LaneController(area, List.of(pit), team, 1, 0, index -> {}, index -> {}, index -> {});
		Pace pace = new Pace();
		lanes.assigned(false, () -> pace.allow(rate, game.nanoTime()));
		lanes.wantsStone(() -> !stoneReached);
		if (repair) {
			lanes.walls(new Walls(new Walls.Cube(area.minX(), area.minY(), area.minZ(), area.maxX(), area.maxY(), area.maxZ()),
				new Walls.Cube(team.minX(), team.minY(), team.minZ(), team.maxX(), team.maxY(), team.maxZ()), openings));
		}
		MineTask mine = new MineTask(game, lanes);
		Integer fall = rock < area.maxY() ? area.maxY() - area.minY() + 1 : null;
		mine.startAt(pit.entryX(), rock + 1, pit.entryZ(), fall);
		lanes.openings(List.of());
		lanes.accesses(openings.stream().filter(a -> a.maxY() >= area.minY() && a.minY() <= area.maxY()
			&& a.maxX() >= area.minX() - 2 && a.minX() <= area.maxX() + 2 && a.maxZ() >= area.minZ() - 2
			&& a.minZ() <= area.maxZ() + 2).toList());
		lanes.afterSector(() -> done[0] = true);
		return mine;
	}

	private SectorSim() {
	}

	public static void main(String[] args) {
		Path run = Path.of(args[0]);
		PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
		for (String worker : args.length > 1 ? new String[] {args[1]} : new String[] {"W1", "W2"}) {
			Scenario scenario = new Scenario(run, worker);
			out.print(scenario.report());
			out.print(TripSim.report(run, worker, scenario.roundTrip));
			// Con otras semillas cambian los botines y su suelta: cuánto se mueve el total, y la velocidad en un hilo.
			List<Integer> totals = new ArrayList<>();
			long ticks = 0, loop = 0, before = System.nanoTime();
			for (int seed = 1; seed <= SEEDS; seed++) {
				Result result = scenario.simulate(seed);
				totals.add(result.ticks);
				ticks += result.ticks;
				loop += result.nanos;
			}
			double seconds = (System.nanoTime() - before) / 1e9;
			totals.sort(null);
			out.printf(Locale.ROOT, "%n%d semillas: ticks mínimo %d, mediana %d, máximo %d; %.0f ticks/s en un hilo (%.0f contando montar cada escenario).%n", SEEDS,
				totals.get(0), totals.get(SEEDS / 2), totals.get(SEEDS - 1), ticks / (loop / 1e9), ticks / seconds);
		}
	}
}
