package dev.benchprobe;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.TreeMap;
import java.util.UUID;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.plugin.java.JavaPlugin;

/** La versión de los hechos según el servidor. Solo observa; todo ocurre en el hilo principal. */
public final class BenchProbe extends JavaPlugin implements Listener {
	private static final Gson GSON = new Gson();

	/** Null cuando no hay una corrida en marcha. */
	private Run run;
	/** Cofre sin fondo de la corrida en marcha, o null. */
	private Block sink;
	/** Zonas pedidas para grabar la corrida siguiente (`/bench zona`); sin ninguna no se graba. */
	private final List<Grabacion.Zone> zones = new ArrayList<>();
	/** La grabación que se está preparando o en marcha, o null. */
	private Grabacion recording;

	private record Run(String name, int startTick, long startNanos, List<JsonObject> events, List<Double> mspt,
		Map<String, Integer> drops, Set<UUID> spawned, Map<String, Integer> despawned, List<Integer> lived, List<Integer> timers,
		Map<String, int[]> players, Map<String, Integer> deposited, Map<String, Integer> burned) {}

	@Override
	public void onEnable() {
		getServer().getPluginManager().registerEvents(this, this);
	}

	/** El servidor se apaga a mitad de una corrida (`--prueba=reinicio`): el resumen queda en disco para el runner. */
	@Override
	public void onDisable() {
		if (run == null) {
			closeRecording();
			return;
		}
		Path file = getDataPath().resolve(run.name + ".summary.json");
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, finish());
		} catch (IOException error) {
			getSLF4JLogger().error("No se pudo guardar {}", file, error);
		}
	}

	@Override
	public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
		if (args.length == 2 && args[0].equals("start") && args[1].matches("[\\w.-]+")) {
			if (run != null) {
				sender.sendPlainMessage("error: ya hay una corrida en marcha");
				return true;
			}
			if (!startRecording(args[1], sender)) return true;
			run = new Run(args[1], getServer().getCurrentTick(), System.nanoTime(), new ArrayList<>(), new ArrayList<>(),
				new TreeMap<>(), new HashSet<>(), new TreeMap<>(), new ArrayList<>(), new ArrayList<>(), new TreeMap<>(), new TreeMap<>(), new TreeMap<>());
			sink = null;
			sender.sendPlainMessage("ok, marcas de Orey borradas: " + clearMarks());
			return true;
		}
		if (args.length == 7 && args[0].equals("zona")) {
			sender.sendPlainMessage(addZone(args));
			return true;
		}
		// Copia la zona por porciones antes de `start`; se repite hasta que conteste `ok`.
		if (args.length == 1 && args[0].equals("prepara")) {
			sender.sendPlainMessage(prepare());
			return true;
		}
		// Cierra la grabación sin cerrar la corrida: lo que el banco limpie después no es parte de ella.
		if (args.length == 1 && args[0].equals("fin-grabacion")) {
			closeRecording();
			sender.sendPlainMessage("ok");
			return true;
		}
		if (args.length == 4 && args[0].equals("sink")) {
			sender.sendPlainMessage(setSink(args));
			return true;
		}
		if (args.length == 1 && args[0].equals("stop")) {
			sender.sendPlainMessage(run == null ? "error: no hay ninguna corrida" : finish());
			return true;
		}
		if (args.length == 1 && args[0].equals("status")) {
			sender.sendPlainMessage(run == null ? "error: no hay ninguna corrida" : status());
			return true;
		}
		return false;
	}

	/**
	 * Orey guarda en el mapa qué casillas puso alguien, y en ellas no coloca mineral. Reponer el terreno con comandos no
	 * las borra: los tapones de corridas anteriores dejaban las paredes con la mitad del mineral que les toca.
	 */
	private int clearMarks() {
		Set<Chunk> chunks = new HashSet<>();
		for (World world : getServer().getWorlds()) chunks.addAll(List.of(world.getLoadedChunks()));
		int cleared = 0;
		for (Chunk chunk : chunks) {
			var data = chunk.getPersistentDataContainer();
			boolean marked = false;
			for (NamespacedKey key : Set.copyOf(data.getKeys())) {
				if (!key.getNamespace().equals("orey") || !key.getKey().startsWith("placed_")) continue;
				byte[] bits = data.get(key, PersistentDataType.BYTE_ARRAY);
				if (bits != null) cleared += BitSet.valueOf(bits).cardinality();
				data.remove(key);
				marked = true;
			}
			if (!marked) continue;
			// Orey tiene una copia en memoria, que solo suelta al descargarse el trozo.
			for (RegisteredListener listener : ChunkUnloadEvent.getHandlerList().getRegisteredListeners()) {
				if (!listener.getPlugin().getName().equalsIgnoreCase("orey")) continue;
				try {
					listener.callEvent(new ChunkUnloadEvent(chunk, false));
				} catch (EventException error) {
					throw new IllegalStateException("Orey no soltó sus marcas", error);
				}
			}
		}
		getSLF4JLogger().info("Marcas de Orey borradas: {}", cleared);
		return cleared;
	}

	private String addZone(String[] args) {
		if (run != null) return "error: ya hay una corrida en marcha";
		closeRecording();
		try {
			int[] c = java.util.Arrays.stream(args, 1, 7).mapToInt(Integer::parseInt).toArray();
			zones.add(Grabacion.Zone.of(c[0], c[1], c[2], c[3], c[4], c[5]));
		} catch (IllegalArgumentException error) {
			return "error: " + error.getMessage();
		}
		return "ok";
	}

	private String prepare() {
		if (run != null) return "error: ya hay una corrida en marcha";
		if (zones.isEmpty()) return "ok";
		if (recording == null) {
			recording = new Grabacion(this, List.copyOf(zones), getDataPath().resolve("preparada.grabacion.jsonl"));
		}
		return recording.capture() ? "ok" : "preparando";
	}

	/** Con zonas, abre la grabación de esta corrida; false si no se pudo, ya contestado. */
	private boolean startRecording(String name, CommandSender sender) {
		if (zones.isEmpty()) return true;
		Path file = getDataPath().resolve(name + ".grabacion.jsonl");
		try {
			if (recording == null) recording = new Grabacion(this, List.copyOf(zones), file);
			recording.file(file);
			recording.begin(name);
		} catch (IOException error) {
			getSLF4JLogger().error("No se pudo grabar {}", file, error);
			sender.sendPlainMessage("error: " + error.getMessage());
			recording = null;
			return false;
		} finally {
			zones.clear();
		}
		return true;
	}

	private void closeRecording() {
		if (recording != null) recording.close();
		recording = null;
	}

	/** Lo que lleva cada jugador y el MSPT p95 hasta ahora, sin cerrar la corrida. */
	private String status() {
		JsonObject players = new JsonObject();
		run.players.forEach((name, counts) -> {
			JsonObject player = new JsonObject();
			player.addProperty("breaks", counts[0]);
			player.addProperty("picked", counts[1]);
			players.add(name, player);
		});
		JsonObject status = new JsonObject();
		status.add("players", players);
		status.addProperty("deposits", run.events.stream().filter(e -> e.get("type").getAsString().equals("deposit")).count());
		status.addProperty("msptP95", percentile95(run.mspt.stream().sorted().toList()));
		return GSON.toJson(status);
	}

	/** `/bench sink x y z`: ese cofre se vacía en cada tick y se cuenta lo recibido. */
	private String setSink(String[] args) {
		if (run == null) return "error: no hay ninguna corrida";
		Block block = getServer().getWorlds().getFirst().getBlockAt(Integer.parseInt(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]));
		if (!(block.getState(false) instanceof Chest)) return "error: ahí no hay un cofre";
		sink = block;
		return "ok";
	}

	private void drainSink() {
		if (sink == null || !(sink.getState(false) instanceof Chest chest)) return;
		Inventory inventory = chest.getInventory();
		if (inventory.isEmpty()) return;
		if (recording != null) recording.beforeDrain(sink);
		for (ItemStack stack : inventory.getContents()) {
			if (stack == null || stack.isEmpty()) continue;
			add(run.deposited, stack);
			JsonObject json = event("deposit", sink.getLocation());
			json.addProperty("item", stack.getType().getKey().toString());
			json.addProperty("amount", stack.getAmount());
			if (!inventory.getViewers().isEmpty()) json.addProperty("player", inventory.getViewers().getFirst().getName());
		}
		inventory.clear();
	}

	private static double percentile95(List<Double> sorted) {
		return sorted.isEmpty() ? 0 : sorted.get((int) ((sorted.size() - 1) * 0.95));
	}

	/** [roturas, objetos recogidos] de un jugador. */
	private int[] counts(Player player) {
		return run.players.computeIfAbsent(player.getName(), name -> new int[2]);
	}

	/** Guarda los eventos y devuelve el resumen en JSON, para que el runner lo lea por RCON. */
	private String finish() {
		closeRecording();
		// Antes de cerrar la corrida: lo que queda en el suelo y dónde estaba cada jugador van a los eventos.
		Map<String, Integer> ground = onGround();
		for (Player player : getServer().getOnlinePlayers()) event("player", player.getLocation()).addProperty("player", player.getName());
		Run done = run;
		run = null;
		List<Double> mspt = done.mspt.stream().sorted().toList();
		JsonObject summary = new JsonObject();
		summary.addProperty("ticks", getServer().getCurrentTick() - done.startTick);
		summary.addProperty("seconds", (System.nanoTime() - done.startNanos) / 1e9);
		summary.addProperty("breaks", done.events.stream()
			.filter(e -> e.get("type").getAsString().equals("break") && !e.get("cancelled").getAsBoolean()).count());
		summary.addProperty("msptP95", percentile95(mspt));
		summary.addProperty("msptMax", mspt.isEmpty() ? 0 : mspt.getLast());
		summary.add("drops", GSON.toJsonTree(done.drops));
		summary.add("ground", GSON.toJsonTree(ground));
		summary.add("deposited", GSON.toJsonTree(done.deposited));
		summary.add("despawned", GSON.toJsonTree(done.despawned));
		summary.add("burned", GSON.toJsonTree(done.burned));
		summary.add("pickupAge", GSON.toJsonTree(ages(done.lived)));
		summary.add("pickupTimer", GSON.toJsonTree(ages(done.timers)));
		Path file = getDataPath().resolve(done.name + ".jsonl");
		try {
			Files.createDirectories(file.getParent());
			Files.write(file, done.events.stream().map(GSON::toJson).toList());
		} catch (IOException error) {
			getSLF4JLogger().error("No se pudo guardar {}", file, error);
			return "error: " + error.getMessage();
		}
		return GSON.toJson(summary);
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onBreak(BlockBreakEvent event) {
		if (run == null) return;
		JsonObject json = blockEvent("break", event.getBlock());
		json.addProperty("cancelled", event.isCancelled());
		json.addProperty("player", event.getPlayer().getName());
		if (!event.isCancelled()) counts(event.getPlayer())[0]++;
	}

	/** Solo se admite la piedra de un parche en la pared; lo decide el runner. */
	@EventHandler(priority = EventPriority.MONITOR)
	public void onPlace(BlockPlaceEvent event) {
		if (run == null) return;
		JsonObject json = blockEvent("place", event.getBlock());
		json.addProperty("cancelled", event.isCancelled());
		json.addProperty("player", event.getPlayer().getName());
	}

	/** `instant` dice si el servidor también consideró instantánea la rotura. */
	@EventHandler(priority = EventPriority.MONITOR)
	public void onDamage(BlockDamageEvent event) {
		if (run != null) blockEvent("start", event.getBlock()).addProperty("instant", event.getInstaBreak());
	}

	/**
	 * Lo que tira un jugador no es algo que suelte el servidor: se apunta como visto antes de que aparezca (este
	 * evento llega antes que `ItemSpawnEvent`) para que no cuente en `drops`.
	 */
	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onDrop(PlayerDropItemEvent event) {
		if (run == null) return;
		Item item = event.getItemDrop();
		run.spawned.add(item.getUniqueId());
		JsonObject json = event("throw", item.getLocation());
		json.addProperty("player", event.getPlayer().getName());
		json.addProperty("item", item.getItemStack().getType().getKey().toString());
		json.addProperty("amount", item.getItemStack().getAmount());
	}

	/** Un objeto destruido por daño (lava, fuego, cactus): el montón aún tiene su cantidad. */
	@EventHandler(priority = EventPriority.MONITOR)
	public void onRemove(EntityRemoveEvent event) {
		if (run == null || !(event.getEntity() instanceof Item item) || event.getCause() != EntityRemoveEvent.Cause.DEATH) return;
		add(run.burned, item.getItemStack());
		itemEvent("burned", item);
	}

	/**
	 * Lo que suelta el servidor, con la cantidad que trae al aparecer. Las fusiones solo mueven cantidades
	 * y cargar un chunk no dispara este evento; aun así, el UUID evita contar dos veces la misma entidad.
	 */
	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onItemSpawn(ItemSpawnEvent event) {
		if (run != null && run.spawned.add(event.getEntity().getUniqueId())) add(run.drops, event.getEntity().getItemStack());
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onItemDespawn(ItemDespawnEvent event) {
		if (run == null) return;
		add(run.despawned, event.getEntity().getItemStack());
		itemEvent("despawn", event.getEntity());
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onPickup(EntityPickupItemEvent event) {
		if (run == null || !(event.getEntity() instanceof Player player)) return;
		int amount = event.getItem().getItemStack().getAmount() - event.getRemaining();
		counts(player)[1] += amount;
		JsonObject json = event("pickup", event.getItem().getLocation());
		json.addProperty("player", player.getName());
		json.addProperty("item", event.getItem().getItemStack().getType().getKey().toString());
		json.addProperty("amount", amount);
		run.lived.add(event.getItem().getTicksLived());
		run.timers.add(despawnTimer(event.getItem()));
	}

	/**
	 * El contador que hace desaparecer un objeto. Al fusionarse dos, se queda el del más nuevo; `getTicksLived`,
	 * en cambio, es la vida de la entidad que sobrevivió. La API no expone el contador.
	 */
	private static int despawnTimer(Item item) {
		try {
			Object handle = item.getClass().getMethod("getHandle").invoke(item);
			return (int) handle.getClass().getMethod("getAge").invoke(handle);
		} catch (ReflectiveOperationException error) {
			throw new IllegalStateException(error);
		}
	}

	private static JsonObject ages(List<Integer> values) {
		if (values.isEmpty()) return null;
		List<Integer> sorted = values.stream().sorted().toList();
		JsonObject json = new JsonObject();
		json.addProperty("n", sorted.size());
		json.addProperty("median", sorted.get((sorted.size() - 1) / 2));
		json.addProperty("p95", sorted.get((int) ((sorted.size() - 1) * 0.95)));
		json.addProperty("max", sorted.getLast());
		json.addProperty("old", sorted.stream().filter(age -> age >= 3600).count());
		return json;
	}

	/** Lo que sigue en el suelo, solo en los chunks cargados; anota cada objeto en los eventos. */
	private Map<String, Integer> onGround() {
		Map<String, Integer> ground = new TreeMap<>();
		for (World world : getServer().getWorlds()) {
			for (Item item : world.getEntitiesByClass(Item.class)) {
				add(ground, item.getItemStack());
				itemEvent("ground", item);
			}
		}
		return ground;
	}

	private static void add(Map<String, Integer> totals, ItemStack stack) {
		totals.merge(stack.getType().getKey().toString(), stack.getAmount(), Integer::sum);
	}

	@EventHandler
	public void onTickEnd(ServerTickEndEvent event) {
		if (run == null) {
			// Sigue copiando aunque el banco tarde en volver a preguntar.
			if (recording != null) recording.capture();
			return;
		}
		run.mspt.add(event.getTickDuration());
		drainSink();
		if (recording != null) recording.tick(event.getTickDuration());
	}

	private JsonObject blockEvent(String type, Block block) {
		JsonObject json = event(type, block.getLocation());
		json.addProperty("state", block.getType().getKey().toString());
		return json;
	}

	private void itemEvent(String type, Item item) {
		JsonObject json = event(type, item.getLocation());
		json.addProperty("item", item.getItemStack().getType().getKey().toString());
		json.addProperty("amount", item.getItemStack().getAmount());
		json.addProperty("lived", item.getTicksLived());
		json.addProperty("timer", despawnTimer(item));
	}

	private JsonObject event(String type, Location location) {
		JsonObject json = new JsonObject();
		json.addProperty("type", type);
		json.addProperty("tick", getServer().getCurrentTick() - run.startTick);
		json.addProperty("tNanos", System.nanoTime());
		json.addProperty("ms", System.currentTimeMillis());
		JsonArray pos = new JsonArray();
		pos.add(location.getBlockX());
		pos.add(location.getBlockY());
		pos.add(location.getBlockZ());
		json.add("pos", pos);
		run.events.add(json);
		return json;
	}
}
