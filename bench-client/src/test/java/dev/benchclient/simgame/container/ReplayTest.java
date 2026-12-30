package dev.benchclient.simgame.container;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.Test;

/**
 * Repite los clics de una corrida grabada y compara lo que ve el cliente, tick a tick, con lo grabado. Solo corre con
 * `SIM_CORRIDA` (carpeta de la corrida) y deja el informe en `build/replay-<worker>.txt`.
 */
class ReplayTest {
	/** 245 ms de ida y vuelta: 5 ticks. */
	private static final int UP = 2;
	private static final int DOWN = 3;

	private static List<JsonObject> read(Path file) throws Exception {
		List<JsonObject> lines = new ArrayList<>();
		try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8))) {
			for (String line; (line = in.readLine()) != null;) {
				if (line.startsWith("{\"k\":\"inv\"") || line.startsWith("{\"k\":\"cont\"") || line.startsWith("{\"k\":\"a\""))
					lines.add(JsonParser.parseString(line).getAsJsonObject());
			}
		}
		return lines;
	}

	@Test
	void replay() throws Exception {
		String run = System.getenv("SIM_CORRIDA");
		assumeTrue(run != null);
		for (String worker : List.of("W1", "W2")) {
			Files.createDirectories(Path.of("build"));
			try (var out = new PrintStream("build/replay-" + worker + ".txt", "UTF-8")) {
				new Worker(Path.of(run), worker, out).run();
			}
		}
	}

	private static String key(ItemStack item) {
		return item.isEmpty() ? "" : item.typeHolder().getRegisteredName().substring(10) + "x" + item.getCount();
	}

	private static String key(JsonObject slot) {
		return slot.get("objeto").isJsonNull() ? "" : slot.get("objeto").getAsString().substring(10) + "x" + slot.get("n").getAsInt();
	}

	private static BlockPos pos(JsonElement p) {
		var a = p.getAsJsonArray();
		return new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
	}

	private static final class Worker {
		private final PrintStream out;
		private final ContainerServer server = new ContainerServer();
		private final ContainerServer.User user;
		private final Inventory inventory = new Inventory(null, new EntityEquipment());
		private final ContainerClient client;
		private final Map<Integer, List<JsonObject>> ticks = new TreeMap<>();
		private final Map<BlockPos, Integer> chests = new HashMap<>();
		private final List<BlockPos> tables = new ArrayList<>();
		/** Lo grabado: inventario y ventana abierta. */
		private final String[] recorded = new String[36];
		private final Map<Integer, String> window = new HashMap<>();
		private int top = -1;
		private int resynced;

		Worker(Path run, String name, PrintStream out) throws Exception {
			this.out = out;
			user = server.join(name, UP, DOWN);
			client = new ContainerClient(user, inventory);
			server.onLog((who, what) -> {
				if (!what.startsWith("abre")) out.println("  [servidor] " + what);
			});
			java.util.Arrays.fill(recorded, "");
			for (JsonObject line : read(run.resolve("grabacion-" + name + ".jsonl.gz"))) {
				ticks.computeIfAbsent(line.get("t").getAsInt(), t -> new ArrayList<>()).add(line);
				if (line.get("k").getAsString().equals("cont") && line.get("ev").getAsString().equals("abre")) {
					String type = line.get("tipo").getAsString();
					if (type.startsWith("ChestMenu")) chests.put(pos(line.get("p")), line.get("casillas").getAsInt() - 36);
					if (type.startsWith("CraftingMenu")) tables.add(pos(line.get("p")));
				}
			}
			chests.forEach(server::chest);
			tables.forEach(server::table);
			for (JsonObject line : read(run.resolve("grabacion-servidor.jsonl.gz"))) {
				if (!line.get("k").getAsString().equals("inv") || !line.get("jug").getAsString().equals(name)
						|| !line.get("fase").getAsString().equals("inicio")) continue;
				for (JsonElement each : line.getAsJsonArray("items")) {
					JsonObject item = each.getAsJsonObject();
					int slot = item.get("casilla").getAsInt();
					if (slot >= 36) continue;
					ItemStack stack = item.has("nombre") ? Items.pack(item.get("nombre").getAsString())
						: Items.stack(item.get("objeto").getAsString(), item.get("n").getAsInt());
					user.inventory().setItem(slot, stack);
					inventory.setItem(slot, stack.copy());
				}
			}
		}

		/** Abre algo: clic derecho en un contenedor o sobre una mochila. */
		private boolean opens(JsonObject a) {
			if (!a.get("k").getAsString().equals("a")) return false;
			String action = a.get("accion").getAsString();
			if (action.equals("usar_en")) return chests.containsKey(pos(a.get("p"))) || tables.contains(pos(a.get("p")));
			return action.equals("clic") && a.get("ventana").getAsInt() == 0 && a.get("boton").getAsInt() == 1
				&& a.get("modo").getAsString().equals("PICKUP");
		}

		private void record(JsonObject line) {
			switch (line.get("k").getAsString()) {
				case "inv" -> {
					int slot = line.get("casilla").getAsInt();
					if (slot < 36) recorded[slot] = key(line);
				}
				case "cont" -> {
					String event = line.get("ev").getAsString();
					if (event.equals("abre")) {
						window.clear();
						top = line.get("casillas").getAsInt() - 36;
					} else if (event.equals("cierra")) {
						top = -1;
					} else {
						for (JsonElement each : line.getAsJsonArray("casillas")) {
							JsonObject slot = each.getAsJsonObject();
							window.put(slot.get("casilla").getAsInt(), key(slot));
						}
					}
				}
				default -> {}
			}
		}

		private String recordedInventory() {
			return String.join(",", recorded);
		}

		private String simInventory() {
			String[] found = new String[36];
			for (int i = 0; i < 36; i++) found[i] = key(inventory.getItem(i));
			return String.join(",", found);
		}

		private String recordedTop() {
			if (top < 0) return "-";
			StringBuilder text = new StringBuilder();
			for (int i = 0; i < top; i++) text.append(window.getOrDefault(i, "")).append(',');
			return text.toString();
		}

		private String simTop() {
			var menu = client.containerMenu();
			if (menu == client.inventoryMenu()) return "-";
			StringBuilder text = new StringBuilder();
			for (int i = 0; i < menu.slots.size() - 36; i++) text.append(key(menu.getSlot(i).getItem())).append(',');
			return text.toString();
		}

		private static String difference(String mine, String theirs) {
			String[] a = mine.split(",", -1), b = theirs.split(",", -1);
			StringBuilder text = new StringBuilder();
			for (int i = 0; i < Math.max(a.length, b.length) && text.length() < 160; i++) {
				String x = i < a.length ? a[i] : "?", y = i < b.length ? b[i] : "?";
				if (!x.equals(y)) text.append(" [").append(i).append(" sim=").append(x).append(" grab=").append(y).append(']');
			}
			return text.toString();
		}

		/** Antes de abrir se copia lo grabado: entre visitas el inventario cambia por lo que no se repite aquí. */
		private void resync() {
			for (int i = 0; i < 36; i++) {
				for (Inventory each : new Inventory[] {inventory, user.inventory()}) {
					if (key(each.getItem(i)).equals(recorded[i])) continue;
					resynced++;
					int x = recorded[i].lastIndexOf('x');
					each.setItem(i, x < 0 ? ItemStack.EMPTY
						: Items.stack("minecraft:" + recorded[i].substring(0, x), Integer.parseInt(recorded[i].substring(x + 1))));
				}
			}
		}

		void run() {
			List<Integer> opens = new ArrayList<>();
			ticks.forEach((t, lines) -> {
				if (lines.stream().anyMatch(this::opens)) opens.add(t);
			});
			Map<Integer, Integer> delays = new TreeMap<>();
			int[] total = new int[6];
			int last = ((TreeMap<Integer, ?>) ticks).lastKey();
			int done = -1;
			for (int w = 0; w < opens.size(); w++) {
				int start = opens.get(w);
				int next = w + 1 < opens.size() ? opens.get(w + 1) : last + 20;
				for (var entry : ((TreeMap<Integer, List<JsonObject>>) ticks).subMap(done + 1, true, start, false).values()) entry.forEach(this::record);
				// Lo que quedó en vuelo de la visita anterior llega antes de recopiar.
				for (int t = Math.max(done + 1, start - 8); t < start; t++) {
					server.tick(t);
					client.tick(t);
				}
				resync();
				for (int t = Math.max(done + 1, start - 4); t < start; t++) {
					server.tick(t);
					client.tick(t);
				}
				int stop = next - 1;
				for (var entry : ((TreeMap<Integer, List<JsonObject>>) ticks).subMap(start, true, next - 1, true).entrySet()) {
					if (entry.getValue().stream().anyMatch(l -> l.get("k").getAsString().equals("a") && l.get("accion").getAsString().equals("cerrar"))) {
						stop = Math.min(next - 1, entry.getKey() + 8);
						break;
					}
				}
				// El contenido del cofre al abrirlo es el punto de partida.
				String type = "?";
				for (int t = start; t <= Math.min(start + 10, stop); t++) {
					for (JsonObject line : ticks.getOrDefault(t, List.of())) {
						if (!line.get("k").getAsString().equals("cont")) continue;
						if (line.get("ev").getAsString().equals("abre")) {
							type = line.get("tipo").getAsString();
							delays.merge((type.startsWith("Shulker") ? 100 : 0) + t - start, 1, Integer::sum);
						} else if (type.startsWith("ChestMenu") && line.get("ev").getAsString().equals("cambia") && abreEn(t)) {
							BlockPos at = opened(start);
							var chest = server.chest(at, chests.get(at));
							chest.clearContent();
							for (JsonElement each : line.getAsJsonArray("casillas")) {
								JsonObject slot = each.getAsJsonObject();
								int i = slot.get("casilla").getAsInt();
								if (i < chests.get(at) && !slot.get("objeto").isJsonNull())
									chest.setItem(i, Items.stack(slot.get("objeto").getAsString(), slot.get("n").getAsInt()));
							}
						}
					}
				}
				List<String> mine = new ArrayList<>(), theirs = new ArrayList<>();
				int clicks = 0;
				String lastMine = "-", lastTheirs = "-", first = null;
				for (int t = start; t <= stop; t++) {
					ticks.getOrDefault(t, List.of()).forEach(this::record);
					server.tick(t);
					client.tick(t);
					// La colocación de recetas no se graba: se envía una ida y vuelta antes de que se recoja el resultado.
					String block = takeAt(t + UP + DOWN);
					if (block != null) client.placeRecipe(block, 9);
					for (JsonObject a : ticks.getOrDefault(t, List.of())) {
						if (!a.get("k").getAsString().equals("a")) continue;
						switch (a.get("accion").getAsString()) {
							case "usar_en" -> {
								if (opens(a)) client.use(pos(a.get("p")));
							}
							case "clic" -> {
								clicks++;
								client.handleContainerInput(a.get("ventana").getAsInt() == 0 ? 0 : client.containerMenu().containerId,
									a.get("casilla").getAsInt(), a.get("boton").getAsInt(), ContainerInput.valueOf(a.get("modo").getAsString()));
							}
							case "cerrar" -> client.closeContainer();
							default -> {}
						}
					}
					String s = simInventory() + "|" + simTop(), r = recordedInventory() + "|" + recordedTop();
					mine.add(s);
					theirs.add(r);
					if (top >= 0 && client.containerMenu() != client.inventoryMenu()) {
						lastMine = simTop();
						lastTheirs = recordedTop();
					}
					if (!s.equals(r) && first == null && (simTop().equals("-") == recordedTop().equals("-")))
						first = "t=" + t + " inv:" + difference(simInventory(), recordedInventory()) + " cont:" + difference(simTop(), recordedTop());
				}
				done = stop;
				int differ = 0, shifted = 0;
				for (int i = 0; i < mine.size(); i++) {
					if (mine.get(i).equals(theirs.get(i))) continue;
					differ++;
					if (i > 0 && mine.get(i).equals(theirs.get(i - 1)) || i + 1 < mine.size() && mine.get(i).equals(theirs.get(i + 1))) shifted++;
				}
				boolean inventoryOk = simInventory().equals(recordedInventory());
				boolean containerOk = lastMine.equals(lastTheirs);
				total[0]++;
				total[1] += mine.size();
				total[2] += differ;
				total[3] += shifted;
				total[4] += inventoryOk ? 1 : 0;
				total[5] += containerOk ? 1 : 0;
				out.printf("%s t=%d..%d clics=%d ticks=%d distintos=%d (a ±1: %d) invFinal=%b contFinal=%b%n", type.split(" ")[0], start, stop,
					clicks, mine.size(), differ, shifted, inventoryOk, containerOk);
				if (first != null) out.println("    primera: " + first);
				if (!inventoryOk) out.println("    final inv:" + difference(simInventory(), recordedInventory()));
				if (!containerOk) out.println("    final cont:" + difference(lastMine, lastTheirs));
			}
			out.printf("TOTAL visitas=%d ticks=%d distintos=%d (a ±1: %d) invFinalOk=%d contFinalOk=%d casillasResincronizadas=%d%n",
				total[0], total[1], total[2], total[3], total[4], total[5], resynced);
			out.println("ticks de abrir a ver (100+ = mochila): " + delays);
			loose("THROW");
			loose("SWAP");
		}

		/** Los clics sin ventana: se parte de lo grabado y se comparan las casillas que cambian durante una ida y vuelta. */
		private void loose(String mode) {
			java.util.Arrays.fill(recorded, "");
			int clicks = 0, compared = 0, wrong = 0, last = -100;
			for (var entry : ((TreeMap<Integer, List<JsonObject>>) ticks).entrySet()) {
				int t = entry.getKey();
				List<JsonObject> now = entry.getValue().stream().filter(a -> a.get("k").getAsString().equals("a")
					&& a.get("accion").getAsString().equals("clic") && a.get("ventana").getAsInt() == 0 && a.get("modo").getAsString().equals(mode)).toList();
				if (!now.isEmpty() && t > last + 8) {
					client.closeContainer();
					resync();
					String[] start = recorded.clone();
					// Lo que provoca la recopia llega antes del clic.
					for (int tick = t - 8; tick < t; tick++) {
						server.tick(tick);
						client.tick(tick);
					}
					var sim = new TreeMap<Integer, String[]>();
					var real = new TreeMap<Integer, String[]>();
					for (int tick = t; tick <= t + 8; tick++) {
						ticks.getOrDefault(tick, List.of()).forEach(this::record);
						server.tick(tick);
						client.tick(tick);
						for (JsonObject a : ticks.getOrDefault(tick, List.of())) {
							if (!a.get("k").getAsString().equals("a") || !a.get("accion").getAsString().equals("clic")
									|| !a.get("modo").getAsString().equals(mode)) continue;
							clicks++;
							client.handleContainerInput(0, a.get("casilla").getAsInt(), a.get("boton").getAsInt(), ContainerInput.valueOf(mode));
						}
						sim.put(tick, simInventory().split(",", -1));
						real.put(tick, recorded.clone());
					}
					// Solo las casillas de los clics: lo recogido del suelo en esos ticks no se repite aquí.
					java.util.Set<Integer> slots = new java.util.TreeSet<>();
					for (int tick = t; tick <= t + 8; tick++) {
						for (JsonObject a : ticks.getOrDefault(tick, List.of())) {
							if (!a.get("k").getAsString().equals("a") || !a.get("accion").getAsString().equals("clic")) continue;
							int slot = a.get("casilla").getAsInt();
							slots.add(slot >= 36 ? slot - 36 : slot);
							if (mode.equals("SWAP")) slots.add(a.get("boton").getAsInt());
						}
					}
					for (int tick = t; tick <= t + 8; tick++) {
						for (int slot : slots) {
							compared++;
							if (!sim.get(tick)[slot].equals(real.get(tick)[slot])) {
								wrong++;
								out.println("    " + mode + " t=" + tick + " casilla " + slot + " antes=" + start[slot] + " sim=" + sim.get(tick)[slot]
									+ " grab=" + real.get(tick)[slot]);
							}
						}
					}
					last = t;
				} else if (t > last + 8) {
					entry.getValue().forEach(this::record);
				}
			}
			out.println(mode + " sin ventana: clics=" + clicks + " casillas-tick=" + compared + " distintas=" + wrong);
		}

		private boolean abreEn(int tick) {
			return ticks.getOrDefault(tick, List.of()).stream()
				.anyMatch(l -> l.get("k").getAsString().equals("cont") && l.get("ev").getAsString().equals("abre"));
		}

		private BlockPos opened(int start) {
			return ticks.get(start).stream().filter(this::opens).map(a -> pos(a.get("p"))).findFirst().orElseThrow();
		}

		/** El bloque que se recoge en ese tick de la casilla de resultado, o null. */
		private String takeAt(int tick) {
			List<JsonObject> lines = ticks.getOrDefault(tick, List.of());
			boolean take = lines.stream().anyMatch(a -> a.get("k").getAsString().equals("a") && a.get("accion").getAsString().equals("clic")
				&& a.get("casilla").getAsInt() == 0 && a.get("ventana").getAsInt() != 0);
			if (!take || !(client.containerMenu() instanceof net.minecraft.world.inventory.CraftingMenu)) return null;
			for (JsonObject line : lines) {
				if (line.get("k").getAsString().equals("inv") && !line.get("objeto").isJsonNull()
						&& line.get("objeto").getAsString().endsWith("_block")) return line.get("objeto").getAsString();
			}
			return null;
		}
	}
}
