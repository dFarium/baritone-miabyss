package dev.benchclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.core.ChestChoice;
import dev.benchclient.core.Deposit;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Worker;
import dev.benchclient.sim.tool.Recorded;
import dev.benchclient.simgame.VanillaData;
import dev.benchclient.simgame.container.Items;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Repite con el `DepositTask` de verdad cada visita grabada al depósito, desde que empieza el primer estado `depo-*`, y
 * compara ticks por estado, inventario y cofres: `./gradlew simDeposito -Pcorrida=<carpeta> [-Pworker=W1]`.
 */
public final class DepositSim {
	private static final int LIMIT = 4000;

	/** Una visita grabada: de `start` a `end`, y el motivo que la pidió. */
	private record Visit(int start, int end, String reason) {}

	private final List<JsonObject> worker;
	private final List<JsonObject> server;
	private final PrintStream out;

	private DepositSim(Path run, String name, PrintStream out) {
		worker = Recorded.lines(run.resolve("grabacion-" + name + ".jsonl.gz"));
		server = Recorded.lines(run.resolve("grabacion-servidor.jsonl.gz"));
		this.out = out;
	}

	private static String kind(JsonObject line) {
		return line.get("k").getAsString();
	}

	private static BlockPos pos(JsonElement element) {
		int[] at = Recorded.block(element);
		return new BlockPos(at[0], at[1], at[2]);
	}

	private static BlockPos point(JsonObject p) {
		return new BlockPos(p.get("x").getAsInt(), p.get("y").getAsInt(), p.get("z").getAsInt());
	}

	/** El estado del worker en cada tick. */
	private TreeMap<Integer, String> states() {
		TreeMap<Integer, String> states = new TreeMap<>();
		String state = null;
		for (JsonObject line : worker) {
			if (!kind(line).equals("t")) continue;
			if (line.has("do")) state = line.get("do").getAsString();
			states.put(line.get("t").getAsInt(), state);
		}
		return states;
	}

	private List<Visit> visits(TreeMap<Integer, String> states) {
		List<Visit> found = new ArrayList<>();
		int start = -1, last = -1;
		for (var each : states.entrySet()) {
			String state = each.getValue();
			boolean deposit = state != null && (state.startsWith("depo") || state.equals("mueve-deposito") || state.equals("mueve-cofres"));
			if (deposit) {
				if (start < 0) start = each.getKey();
				last = each.getKey();
			} else if (start >= 0) {
				found.add(new Visit(start, last, ""));
				start = -1;
			}
		}
		if (start >= 0) found.add(new Visit(start, last, ""));
		// Se empieza en la entrada: el primer tick que ya no es el trayecto desde el sector.
		return found.stream().map(visit -> {
			int entry = visit.start;
			while (entry < visit.end && states.get(entry).equals("mueve-deposito")) entry++;
			boolean unload = states.subMap(visit.start, true, visit.end, true).containsValue("mueve-deposito")
				&& states.subMap(entry, true, visit.end, true).values().stream().filter("depo-mochila"::equals).count() > 1;
			boolean trip = states.get(visit.start).equals("mueve-deposito");
			return new Visit(entry, visit.end, !trip ? "guardar" : unload ? "espera" : "sector");
		}).toList();
	}

	private JsonObject config(int tick) {
		JsonObject found = null;
		for (JsonObject line : worker) {
			if (line.get("t").getAsInt() > tick) break;
			if (kind(line).equals("msg") && line.get("tipo").getAsString().equals("ConfigurationChanged")) {
				found = line.getAsJsonObject("cuerpo").getAsJsonObject("body");
			}
		}
		return found;
	}

	private SimWorld region() {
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
			return world;
		}
		throw new IllegalStateException("La grabación del servidor no tiene la región inicial");
	}

	private long gameTime(List<JsonObject> lines, String kind, int tick) {
		for (JsonObject line : lines) {
			if (kind(line).equals(kind) && line.get("t").getAsInt() == tick) return line.get("gt").getAsLong();
		}
		throw new IllegalStateException("Sin el tick " + tick);
	}

	/** El contenido grabado en el servidor de cada cofre en ese momento, por posición y casilla. */
	private Map<BlockPos, Map<Integer, JsonObject>> chests(long time) {
		Map<Integer, Long> times = new HashMap<>();
		for (JsonObject line : server) if (kind(line).equals("tick")) times.put(line.get("t").getAsInt(), line.get("gt").getAsLong());
		Map<BlockPos, Map<Integer, JsonObject>> found = new HashMap<>();
		for (JsonObject line : server) {
			if (!kind(line).equals("cont")) continue;
			if (line.get("t").getAsInt() != 0 && times.getOrDefault(line.get("t").getAsInt(), Long.MAX_VALUE) > time) continue;
			Map<Integer, JsonObject> slots = new HashMap<>();
			for (JsonElement item : line.getAsJsonArray("items")) slots.put(item.getAsJsonObject().get("casilla").getAsInt(), item.getAsJsonObject());
			found.put(pos(line.get("p")), slots);
		}
		return found;
	}

	/**
	 * El contenido de un cofre como se ve al abrirlo. El servidor lo graba por bloque: en un doble, la otra mitad es la
	 * casilla al este y va detrás (comprobado en la grabación: lo primero que entra aparece en la del cofre pulsado).
	 */
	private static List<ItemStack> content(Map<BlockPos, Map<Integer, JsonObject>> chests, BlockPos chest, boolean single) {
		List<ItemStack> items = new ArrayList<>(NonNullList.withSize(single ? 27 : 54, ItemStack.EMPTY));
		for (int half = 0; half < (single ? 1 : 2); half++) {
			int base = half * 27;
			chests.getOrDefault(chest.east(half), Map.of()).forEach((slot, item) -> items.set(base + slot,
				Items.stack(item.get("objeto").getAsString(), item.get("n").getAsInt())));
		}
		return items;
	}

	private static Map<String, Integer> totals(Iterable<ItemStack> items) {
		Map<String, Integer> totals = new TreeMap<>();
		for (ItemStack item : items) {
			if (!item.isEmpty()) totals.merge(item.typeHolder().getRegisteredName().substring(10), item.getCount(), Integer::sum);
		}
		return totals;
	}

	/** El inventario grabado justo antes de `tick`, con el nombre de las mochilas y lo último que se vio dentro. */
	private Map<Integer, ItemStack> inventory(int tick) {
		var enchantments = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.ENCHANTMENT);
		Map<Integer, JsonObject> slots = new TreeMap<>();
		Map<String, List<ItemStack>> packs = new HashMap<>();
		Map<Integer, ItemStack> view = new TreeMap<>();
		String open = null;
		for (JsonObject line : worker) {
			if (line.get("t").getAsInt() >= tick) break;
			if (kind(line).equals("inv")) slots.put(line.get("casilla").getAsInt(), line);
			if (!kind(line).equals("cont")) continue;
			switch (line.get("ev").getAsString()) {
				case "abre" -> {
					String type = line.get("tipo").getAsString();
					open = type.startsWith("ShulkerBoxMenu ") ? type.substring("ShulkerBoxMenu ".length()) : null;
					view.clear();
				}
				case "cierra" -> open = null;
				default -> {
					if (open == null) continue;
					for (JsonElement each : line.getAsJsonArray("casillas")) {
						JsonObject slot = each.getAsJsonObject();
						int index = slot.get("casilla").getAsInt();
						if (index >= 27) continue;
						view.put(index, slot.get("objeto").isJsonNull() ? ItemStack.EMPTY
							: Items.stack(slot.get("objeto").getAsString(), slot.get("n").getAsInt()));
					}
					List<ItemStack> content = new ArrayList<>(NonNullList.withSize(27, ItemStack.EMPTY));
					view.forEach(content::set);
					packs.put(open, content);
				}
			}
		}
		Map<Integer, String> names = new HashMap<>();
		for (JsonObject line : server) {
			if (!kind(line).equals("inv") || !line.get("fase").getAsString().equals("inicio")) continue;
			for (JsonElement each : line.getAsJsonArray("items")) {
				JsonObject item = each.getAsJsonObject();
				// Cada worker lleva las suyas en las mismas casillas: se distinguen por el prefijo de las ventanas vistas.
				if (item.has("nombre") && line.get("jug").getAsString().equals(player)) names.put(item.get("casilla").getAsInt(), item.get("nombre").getAsString());
			}
		}
		Map<Integer, ItemStack> found = new TreeMap<>();
		slots.forEach((slot, line) -> {
			if (slot >= 36 || line.get("objeto").isJsonNull()) return;
			ItemStack stack = Items.stack(line.get("objeto").getAsString(), line.get("n").getAsInt());
			if (names.containsKey(slot) && line.get("objeto").getAsString().endsWith("shulker_box")) {
				stack = Items.pack(names.get(slot));
				List<ItemStack> content = packs.get(names.get(slot));
				if (content != null) stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(content));
			}
			if (line.has("encantamientos")) {
				for (var entry : line.getAsJsonObject("encantamientos").entrySet()) {
					stack.enchant(enchantments.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, Identifier.parse(entry.getKey()))),
						entry.getValue().getAsInt());
				}
			}
			if (line.get("objeto").getAsString().endsWith("_pickaxe")) stack.set(DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
			found.put(slot, stack);
		});
		return found;
	}

	private String player;

	/** Una visita en marcha. El reloj es el del juego grabado, común a los dos workers. */
	private final class Session {
		final Visit visit;
		final SimGame game;
		final DepositTask deposit;
		final Worker tasks = new Worker();
		final Map<String, Integer> sim = new TreeMap<>();
		final Map<BlockPos, Map<Integer, JsonObject>> before, after;
		final List<BlockPos> used = new ArrayList<>();
		final long from;
		int ticks;
		String error;

		boolean done() {
			return deposit.pending() == null || error != null || ticks >= LIMIT;
		}

		void tick(long now) {
			game.begin(now);
			if (deposit.pending() != null) {
				Trace.begin();
				tasks.observe();
				tasks.tick();
				Trace.finish(game.options().keyUp().isDown() || game.route().pathing());
				sim.merge(Trace.current().text(), 1, Integer::sum);
				ticks++;
			}
			game.end();
		}

		/** `shared`: los contenedores del que ya está, o null para montarlos con lo grabado. */
		Session(Visit visit, SimStorage shared) {
			this.visit = visit;
			JsonObject config = config(visit.start);
			game = new SimGame(region(), region(), 5, pos -> List.of(), 1);
			if (shared != null) game.share(shared);
			game.route(new SimStraightRoute(game));
		JsonObject now = new JsonObject();
		for (JsonObject line : worker) {
			if (kind(line).equals("t") && line.get("t").getAsInt() < visit.start) line.entrySet().forEach(e -> now.add(e.getKey(), e.getValue()));
		}
		double[] at = Recorded.vector(now.get("pos"));
		game.place(at[0], at[1], at[2], 0, 0, 0, true, now.get("yaw").getAsFloat(), now.get("comida").getAsInt(), 2, now.get("mano").getAsInt());
		Map<Integer, ItemStack> carried = inventory(visit.start);
		carried.forEach(game.inventory()::setItem);

		from = gameTime(worker, "t", visit.start);
		before = chests(from);
		after = chests(gameTime(worker, "t", visit.end) + 10);
		List<DepositTask.Depot> depots = new ArrayList<>(), tools = new ArrayList<>(), potions = new ArrayList<>(), food = new ArrayList<>();
		DepositTask.Depot table = null;
		for (JsonElement entry : config.getAsJsonArray("storage")) {
			JsonObject site = entry.getAsJsonObject();
			BlockPos chest = point(site.getAsJsonObject("chest")), stand = point(site.getAsJsonObject("stand"));
			String category = site.get("category").getAsString();
			DepositTask.Depot depot = new DepositTask.Depot(chest, stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, switch (category) {
				case "valuables" -> ChestChoice.Category.VALUABLES;
				case "lava" -> ChestChoice.Category.LAVA;
				default -> ChestChoice.Category.STONE;
			});
			switch (category) {
				case "stone", "valuables", "lava" -> depots.add(depot);
				case "crafting" -> table = depot;
				case "tools" -> tools.add(depot);
				case "potions" -> potions.add(depot);
				case "food" -> food.add(depot);
				default -> {}
			}
			if (category.equals("crafting")) game.storage().server.table(chest);
			else if (!category.equals("lava") && !category.equals("safe")) {
				// El cofre de comida y el de picos son sencillos; los de guardar, dobles.
				boolean single = category.equals("food") || category.equals("potions");
				var container = game.storage().server.chest(chest, single ? 27 : 54);
				List<ItemStack> start = content(before, chest, single);
				if (shared == null) for (int i = 0; i < start.size(); i++) container.setItem(i, start.get(i).copy());
				used.add(chest);
			}
		}
		deposit = new DepositTask(game, null, depots,
			k -> config.get(k == Deposit.Kind.STONE ? "stoneReached" : "cobbleReached").getAsBoolean());
		deposit.table(table);
		deposit.tools(tools);
		deposit.supplies(potions, food);
		deposit.request(visit.reason.equals("guardar") ? "sector" : visit.reason);

		tasks.add(deposit);
		}

		void report() {
			TreeMap<Integer, String> states = states();
			Map<String, Integer> real = new TreeMap<>();
			states.subMap(visit.start, true, visit.end, true).values().forEach(s -> real.merge(s, 1, Integer::sum));
		out.printf("%n### %s visita «%s» (ticks %d–%d)%n%n| estado | real | simulado |%n|---|---|---|%n", player, visit.reason, visit.start, visit.end);
		out.println("| total | " + (visit.end - visit.start + 1) + " | " + ticks + " |");
		sim.keySet().forEach(s -> real.putIfAbsent(s, 0));
		real.forEach((s, n) -> out.println("| `" + s + "` | " + n + " | " + sim.getOrDefault(s, 0) + " |"));
		if (error != null) out.println("**Falló**: " + error);
		if (deposit.pending() != null) out.println("**Sin terminar** en " + ticks + " ticks: " + deposit.pending());
		Map<String, Integer> recordedInventory = totals(inventory(visit.end + 6).values());
		Map<String, Integer> mine = totals(game.inventory().getNonEquipmentItems());
		out.println("\nInventario final " + (mine.equals(recordedInventory) ? "igual" : "distinto: simulado " + mine + ", real " + recordedInventory));
		for (BlockPos chest : used) {
			var content = game.storage().server.chest(chest, 54);
			List<ItemStack> items = new ArrayList<>();
			for (int i = 0; i < content.getContainerSize(); i++) items.add(content.getItem(i));
			boolean single = content.getContainerSize() == 27;
			Map<String, Integer> start = totals(content(before, chest, single));
			Map<String, Integer> end = totals(content(after, chest, single));
			Map<String, Integer> simulated = totals(items);
			if (start.equals(end) && start.equals(simulated)) continue;
			out.println("cofre " + chest.toShortString() + (simulated.equals(end) ? " igual: " + end : " distinto: simulado " + simulated + ", real " + end));
		}
		out.println("tirados " + game.counts.getOrDefault("tirados", 0));
		}
	}

	/** Corre las sesiones a la vez, cada una desde su momento grabado. */
	private static void play(List<DepositSim> sims, List<Visit> visits) {
		long[] from = new long[sims.size()];
		for (int i = 0; i < from.length; i++) from[i] = sims.get(i).gameTime(sims.get(i).worker, "t", visits.get(i).start);
		List<Session> sessions = new ArrayList<>(java.util.Collections.nCopies(from.length, null));
		SimStorage shared = null;
		long first = java.util.Arrays.stream(from).min().orElseThrow();
		Trace.enable(true);
		try {
			int tail = 12;
			for (long now = first; tail > 0; now++) {
				boolean busy = false;
				for (int i = 0; i < from.length; i++) {
					if (now < from[i]) {
						busy = true;
						continue;
					}
					if (sessions.get(i) == null) {
						sessions.set(i, sims.get(i).new Session(visits.get(i), shared));
						if (shared == null) shared = sessions.get(i).game.storage();
					}
					Session session = sessions.get(i);
					try {
						session.tick(now);
					} catch (RuntimeException failure) {
						session.error = failure.toString();
					}
					busy |= !session.done();
					// El que terminó se va: no ocupa sitio.
					if (session.done()) shared.leave(session.game);
				}
				if (!busy) tail--;
			}
		} finally {
			Trace.enable(false);
		}
		sessions.forEach(Session::report);
	}

	private static DepositSim of(Path run, String name, PrintStream out) {
		DepositSim sim = new DepositSim(run, name, out);
		sim.player = name;
		return sim;
	}

	public static void main(String[] args) {
		VanillaData.start();
		PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
		Path run = Path.of(args[0]);
		for (String name : args.length > 1 ? new String[] {args[1]} : new String[] {"W1", "W2"}) {
			DepositSim sim = of(run, name, out);
			for (Visit visit : sim.visits(sim.states())) play(List.of(sim), List.of(visit));
		}
		if (args.length > 1) return;
		out.println("\n## Los dos a la vez: el primer viaje de cada uno, sobre los mismos cofres");
		List<DepositSim> both = List.of(of(run, "W1", out), of(run, "W2", out));
		play(both, both.stream().map(sim -> sim.visits(sim.states()).getFirst()).toList());
	}
}
