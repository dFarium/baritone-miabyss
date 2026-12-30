package dev.benchprobe;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.logging.Level;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.ShulkerBox;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * `grabacion-servidor.jsonl` (docs/20-grabacion.md): la verdad del servidor. Solo observa. El hilo principal arma
 * cada línea y otro la escribe.
 */
final class Grabacion implements Listener {
	/** Bloques por tick del barrido que encuentra lo que no dispara evento (las vetas de Orey). */
	private static final int SWEEP = 2_000;
	/** Bloques por tick al copiar la zona antes de empezar. */
	private static final int CAPTURE = 20_000;
	/** Los mobs se anotan cada tantos ticks. */
	private static final int MOB_TICKS = 5;
	private static final int PING_TICKS = 20;
	/** Lo que tiene que moverse un objeto para anotarlo otra vez. */
	private static final double ITEM_STEP = 0.25;
	private static final int QUEUE = 200_000;
	private static final Gson GSON = new Gson();
	private static final Object END = new Object();

	/** Una caja con la copia de sus bloques (índices de la paleta), en orden y, z, x. */
	record Zone(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int[] copy) {
		static Zone of(int x1, int y1, int z1, int x2, int y2, int z2) {
			int minX = Math.min(x1, x2), minY = Math.min(y1, y2), minZ = Math.min(z1, z2);
			int maxX = Math.max(x1, x2), maxY = Math.max(y1, y2), maxZ = Math.max(z1, z2);
			long size = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
			if (size > 20_000_000) throw new IllegalArgumentException("zona demasiado grande: " + size);
			return new Zone(minX, minY, minZ, maxX, maxY, maxZ, new int[(int) size]);
		}

		boolean has(int x, int y, int z) {
			return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
		}

		int index(int x, int y, int z) {
			return ((y - minY) * (maxZ - minZ + 1) + (z - minZ)) * (maxX - minX + 1) + (x - minX);
		}

		Pos at(int index) {
			int width = maxX - minX + 1, depth = maxZ - minZ + 1;
			return new Pos(minX + index % width, minY + index / (width * depth), minZ + index / width % depth);
		}
	}

	record Pos(int x, int y, int z) {
		static Pos of(Block block) {
			return new Pos(block.getX(), block.getY(), block.getZ());
		}
	}

	private record Cause(String por, String jug) {}

	private static final class Tracked {
		final Item item;
		Location logged;
		boolean ground;
		int amount;

		Tracked(Item item) {
			this.item = item;
			this.logged = item.getLocation();
			this.ground = item.isOnGround();
			this.amount = item.getItemStack().getAmount();
		}
	}

	private final JavaPlugin plugin;
	private final World world;
	private final List<Zone> zones;
	private Path file;
	private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>(QUEUE);
	private final Map<BlockData, Integer> ids = new HashMap<>();
	private final List<String> palette = new ArrayList<>();
	private final Map<Pos, Cause> pending = new LinkedHashMap<>();
	private final Map<Pos, ItemStack[]> containers = new LinkedHashMap<>();
	private final Map<Integer, Tracked> items = new LinkedHashMap<>();
	private final Map<Integer, LivingEntity> mobs = new LinkedHashMap<>();
	private final Map<Integer, Location> mobPositions = new HashMap<>();
	private final Map<java.util.UUID, Pos> dropOrigin = new HashMap<>();
	private final Map<java.util.UUID, String> thrown = new HashMap<>();
	private final Map<String, JsonObject> players = new HashMap<>();
	private Thread writer;
	private int lost;
	private int startTick;
	private int captureZone, captureIndex;
	private int sweepZone, sweepIndex;
	private boolean open;

	Grabacion(JavaPlugin plugin, List<Zone> zones, Path file) {
		this.plugin = plugin;
		this.world = plugin.getServer().getWorlds().getFirst();
		this.zones = zones;
		this.file = file;
	}

	/** El nombre de la corrida no se sabe mientras se prepara. */
	void file(Path file) {
		this.file = file;
	}

	/** Copia otra porción de la zona; true cuando está entera. */
	boolean capture() {
		for (int left = CAPTURE; left > 0 && captureZone < zones.size(); left--) {
			Zone zone = zones.get(captureZone);
			Pos p = zone.at(captureIndex);
			zone.copy()[captureIndex] = id(world.getBlockData(p.x(), p.y(), p.z()));
			if (++captureIndex == zone.copy().length) {
				captureZone++;
				captureIndex = 0;
			}
		}
		return captureZone >= zones.size();
	}

	private int id(BlockData data) {
		Integer known = ids.get(data);
		if (known != null) return known;
		palette.add(data.getAsString());
		ids.put(data, palette.size() - 1);
		return palette.size() - 1;
	}

	/** Empieza a escribir: cabecera, mundo, contenedores, inventarios y lo que ya hay. */
	void begin(String name) throws IOException {
		while (!capture()) { /* Sin `prepara` se copia de golpe. */ }
		Files.createDirectories(file.getParent());
		BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
		writer = new Thread(() -> write(out), "bench-grabacion");
		writer.start();
		startTick = plugin.getServer().getCurrentTick();
		open = true;
		header(name);
		// Lo que cambiara entre la copia y este momento.
		sweepAll(false);
		regions("inicio");
		for (Zone zone : zones) findContainers(zone);
		for (Pos p : List.copyOf(containers.keySet())) {
			containers.put(p, null);
			container(p, "inicio");
		}
		for (Player player : plugin.getServer().getOnlinePlayers()) inventory(player, "inicio");
		for (Entity entity : world.getEntities()) {
			if (entity instanceof Item item) appeared(item, "inicio");
			else if (entity instanceof LivingEntity living && !(entity instanceof Player)) mob(living, "inicio");
		}
		plugin.getServer().getPluginManager().registerEvents(this, plugin);
	}

	private void write(BufferedWriter out) {
		try (out) {
			for (;;) {
				Object next = queue.take();
				if (next == END) return;
				out.write(GSON.toJson((JsonElement) next));
				out.write('\n');
				// Con la cola vacía se vuelca: un cierre brusco no pierde lo ya pasado.
				if (queue.isEmpty()) out.flush();
			}
		} catch (IOException error) {
			plugin.getLogger().log(Level.SEVERE, "No se pudo escribir " + file, error);
		} catch (InterruptedException error) {
			Thread.currentThread().interrupt();
		}
	}

	/** Cierra con el estado final y espera a que todo quede en disco. */
	void close() {
		if (!open) return;
		flushPending();
		sweepAll(true);
		regions("fin");
		for (Zone zone : zones) findContainers(zone);
		for (Pos p : List.copyOf(containers.keySet())) container(p, "fin");
		for (Player player : plugin.getServer().getOnlinePlayers()) inventory(player, "fin");
		tickItems();
		for (Tracked tracked : items.values()) {
			if (!tracked.item.isValid()) continue;
			JsonObject line = itemState(tracked);
			line.addProperty("fin", "en-el-suelo");
			put(line);
		}
		open = false;
		org.bukkit.event.HandlerList.unregisterAll(this);
		if (lost > 0) {
			JsonObject line = line("perdidos");
			line.addProperty("n", lost);
			lost = 0;
			queue.offer(line);
		}
		try {
			queue.put(END);
			writer.join(60_000);
		} catch (InterruptedException error) {
			Thread.currentThread().interrupt();
		}
	}

	private JsonObject line(String k) {
		JsonObject line = new JsonObject();
		line.addProperty("k", k);
		line.addProperty("t", plugin.getServer().getCurrentTick() - startTick);
		return line;
	}

	/** El objeto no se vuelve a tocar después de esto: lo serializa el otro hilo. */
	private void put(JsonObject line) {
		if (!queue.offer(line)) lost++;
	}

	private void header(String name) {
		JsonObject line = line("cab");
		line.addProperty("v", 1);
		line.addProperty("nombre", name);
		line.addProperty("ms", System.currentTimeMillis());
		line.addProperty("gt", world.getGameTime());
		line.addProperty("version", plugin.getServer().getVersion());
		line.addProperty("minecraft", plugin.getServer().getMinecraftVersion());
		line.addProperty("mundo", world.getName());
		line.addProperty("semilla", world.getSeed());
		line.addProperty("dificultad", world.getDifficulty().name());
		line.addProperty("barrido", SWEEP);
		line.addProperty("distanciaSimulacion", world.getSimulationDistance());
		JsonArray plugins = new JsonArray();
		for (var other : plugin.getServer().getPluginManager().getPlugins()) {
			plugins.add(other.getName() + " " + other.getPluginMeta().getVersion());
		}
		line.add("plugins", plugins);
		JsonObject rules = new JsonObject();
		for (GameRule<?> rule : Registry.GAME_RULE) {
			try {
				rules.addProperty(rule.getKey().toString(), String.valueOf(world.getGameRuleValue(rule)));
			} catch (IllegalArgumentException unavailable) {
				// Reglas de funciones experimentales que este mundo no tiene.
			}
		}
		line.add("reglas", rules);
		put(line);
	}

	private void regions(String phase) {
		for (Zone zone : zones) {
			JsonObject line = line("region");
			line.addProperty("fase", phase);
			line.add("min", triple(zone.minX(), zone.minY(), zone.minZ()));
			line.add("max", triple(zone.maxX(), zone.maxY(), zone.maxZ()));
			Map<Integer, Integer> local = new LinkedHashMap<>();
			JsonArray runs = new JsonArray();
			int[] copy = zone.copy();
			for (int i = 0; i < copy.length;) {
				int j = i + 1;
				while (j < copy.length && copy[j] == copy[i]) j++;
				JsonArray run = new JsonArray();
				run.add(local.computeIfAbsent(copy[i], unused -> local.size()));
				run.add(j - i);
				runs.add(run);
				i = j;
			}
			JsonArray names = new JsonArray();
			local.keySet().forEach(global -> names.add(palette.get(global)));
			line.add("pal", names);
			line.add("rle", runs);
			put(line);
		}
	}

	/** Compara una casilla con la copia y, si cambió, lo anota. */
	private void check(Pos p, Cause cause, boolean atEnd) {
		int now = -1, before = -1;
		for (Zone zone : zones) {
			if (!zone.has(p.x(), p.y(), p.z())) continue;
			if (now < 0) now = id(world.getBlockData(p.x(), p.y(), p.z()));
			int i = zone.index(p.x(), p.y(), p.z());
			if (zone.copy()[i] == now) continue;
			before = zone.copy()[i];
			zone.copy()[i] = now;
		}
		if (before < 0) return;
		JsonObject line = line("b");
		line.add("p", triple(p.x(), p.y(), p.z()));
		line.addProperty("de", palette.get(before));
		line.addProperty("a", palette.get(now));
		line.addProperty("por", cause.por());
		if (cause.jug() != null) line.addProperty("jug", cause.jug());
		if (atEnd) line.addProperty("alFinal", true);
		put(line);
	}

	private void queueCheck(Block block, String por, String jug) {
		Cause known = pending.get(Pos.of(block));
		if (known == null || known.por().equals("barrido")) pending.put(Pos.of(block), new Cause(por, jug));
	}

	/** Los eventos llegan antes de que el bloque cambie: se mira al acabar el tick. */
	private void flushPending() {
		pending.forEach((p, cause) -> check(p, cause, false));
		pending.clear();
	}

	private void sweep() {
		for (int left = SWEEP; left > 0; left--) {
			Zone zone = zones.get(sweepZone);
			Pos p = zone.at(sweepIndex);
			// Barrer no debe cargar chunks.
			if (world.isChunkLoaded(p.x() >> 4, p.z() >> 4)) check(p, new Cause("barrido", null), false);
			if (++sweepIndex == zone.copy().length) {
				sweepIndex = 0;
				sweepZone = (sweepZone + 1) % zones.size();
			}
		}
	}

	private void sweepAll(boolean atEnd) {
		for (Zone zone : zones) {
			for (int i = 0; i < zone.copy().length; i++) check(zone.at(i), new Cause("barrido", null), atEnd);
		}
	}

	private void findContainers(Zone zone) {
		for (int cx = zone.minX() >> 4; cx <= zone.maxX() >> 4; cx++) {
			for (int cz = zone.minZ() >> 4; cz <= zone.maxZ() >> 4; cz++) {
				for (var state : world.getChunkAt(cx, cz).getTileEntities(false)) {
					if (state instanceof Container && zone.has(state.getX(), state.getY(), state.getZ())) {
						containers.putIfAbsent(new Pos(state.getX(), state.getY(), state.getZ()), null);
					}
				}
			}
		}
	}

	/** Anota el contenedor si cambió; al empezar y al terminar, siempre. Cada mitad de un cofre doble, aparte. */
	private void container(Pos p, String phase) {
		if (!world.isChunkLoaded(p.x() >> 4, p.z() >> 4) && phase == null) return;
		Block block = world.getBlockAt(p.x(), p.y(), p.z());
		ItemStack[] contents = new ItemStack[0];
		if (block.getState(false) instanceof Container state) {
			contents = (state instanceof Chest chest ? chest.getBlockInventory() : state.getInventory()).getContents();
		}
		ItemStack[] known = containers.get(p);
		if (phase == null && Arrays.equals(known, contents)) return;
		ItemStack[] kept = new ItemStack[contents.length];
		for (int i = 0; i < kept.length; i++) kept[i] = contents[i] == null ? null : contents[i].clone();
		containers.put(p, kept);
		JsonObject line = line("cont");
		line.add("p", triple(p.x(), p.y(), p.z()));
		line.addProperty("tipo", block.getType().getKey().toString());
		if (phase != null) line.addProperty("fase", phase);
		line.add("items", slots(kept));
		put(line);
	}

	/** Antes de vaciar el cofre sin fondo, para que se vea lo que recibió. */
	void beforeDrain(Block sink) {
		if (open && containers.containsKey(Pos.of(sink))) container(Pos.of(sink), null);
	}

	private void inventory(Player player, String phase) {
		JsonObject line = line("inv");
		line.addProperty("jug", player.getName());
		line.addProperty("id", player.getEntityId());
		line.addProperty("fase", phase);
		line.add("items", slots(player.getInventory().getContents()));
		put(line);
	}

	private static JsonArray slots(ItemStack[] contents) {
		JsonArray list = new JsonArray();
		for (int i = 0; i < contents.length; i++) {
			if (contents[i] == null || contents[i].isEmpty()) continue;
			JsonObject slot = item(contents[i]);
			slot.addProperty("casilla", i);
			list.add(slot);
		}
		return list;
	}

	private static JsonObject item(ItemStack stack) {
		JsonObject json = new JsonObject();
		json.addProperty("objeto", stack.getType().getKey().toString());
		json.addProperty("n", stack.getAmount());
		ItemMeta meta = stack.getItemMeta();
		int durability = stack.getType().getMaxDurability();
		if (durability > 0) json.addProperty("durabilidad", durability - (meta instanceof Damageable d ? d.getDamage() : 0));
		if (!stack.getEnchantments().isEmpty()) {
			JsonObject enchantments = new JsonObject();
			stack.getEnchantments().forEach((e, level) -> enchantments.addProperty(e.getKey().toString(), level));
			json.add("encantamientos", enchantments);
		}
		if (meta != null && meta.hasDisplayName()) {
			json.addProperty("nombre", PlainTextComponentSerializer.plainText().serialize(meta.displayName()));
		}
		if (meta instanceof BlockStateMeta state && state.hasBlockState() && state.getBlockState() instanceof ShulkerBox box) {
			json.add("dentro", slots(box.getInventory().getContents()));
		}
		return json;
	}

	private static JsonArray triple(int x, int y, int z) {
		JsonArray list = new JsonArray();
		list.add(x);
		list.add(y);
		list.add(z);
		return list;
	}

	private static JsonArray decimals(double... values) {
		JsonArray list = new JsonArray();
		for (double value : values) list.add(Math.round(value * 1_000) / 1_000.0);
		return list;
	}

	private static void motion(JsonObject line, Entity entity) {
		Location at = entity.getLocation();
		line.add("pos", decimals(at.getX(), at.getY(), at.getZ()));
		var speed = entity.getVelocity();
		line.add("vel", decimals(speed.getX(), speed.getY(), speed.getZ()));
		line.addProperty("suelo", entity.isOnGround());
	}

	// Cada tick.

	void tick(double mspt) {
		long start = System.nanoTime();
		flushPending();
		sweep();
		for (Pos p : List.copyOf(containers.keySet())) container(p, null);
		tickItems();
		int tick = plugin.getServer().getCurrentTick() - startTick;
		if (tick % MOB_TICKS == 0) tickMobs();
		JsonObject line = line("tick");
		line.addProperty("ms", System.currentTimeMillis());
		line.addProperty("gt", world.getGameTime());
		line.addProperty("mspt", mspt);
		JsonObject moved = new JsonObject();
		for (Player player : plugin.getServer().getOnlinePlayers()) {
			JsonObject now = new JsonObject();
			Location at = player.getLocation();
			now.add("pos", decimals(at.getX(), at.getY(), at.getZ()));
			now.add("mira", decimals(at.getYaw(), at.getPitch()));
			now.add("vida", new JsonPrimitive(Math.round(player.getHealth() * 10) / 10.0));
			now.add("comida", new JsonPrimitive(player.getFoodLevel()));
			JsonObject known = players.put(player.getName(), now);
			JsonObject changed = new JsonObject();
			for (var entry : now.entrySet()) {
				if (known == null || !Objects.equals(known.get(entry.getKey()), entry.getValue())) changed.add(entry.getKey(), entry.getValue());
			}
			if (tick % PING_TICKS == 0) changed.addProperty("ping", player.getPing());
			if (!changed.isEmpty()) moved.add(player.getName(), changed);
		}
		if (!moved.isEmpty()) line.add("j", moved);
		// Lo que costó grabar este tick, para ajustar el barrido con datos.
		line.addProperty("us", (System.nanoTime() - start) / 1_000);
		put(line);
	}

	// Objetos.

	private void appeared(Item item, String phase) {
		Tracked tracked = new Tracked(item);
		items.put(item.getEntityId(), tracked);
		JsonObject line = line("o+");
		line.addProperty("id", item.getEntityId());
		for (var entry : item(item.getItemStack()).entrySet()) line.add(entry.getKey(), entry.getValue());
		motion(line, item);
		line.addProperty("retardo", item.getPickupDelay());
		Pos origin = dropOrigin.remove(item.getUniqueId());
		if (origin != null) line.add("de", triple(origin.x(), origin.y(), origin.z()));
		String by = thrown.remove(item.getUniqueId());
		if (by != null) line.addProperty("jug", by);
		if (phase != null) line.addProperty("fase", phase);
		put(line);
	}

	private JsonObject itemState(Tracked tracked) {
		JsonObject line = line("o");
		line.addProperty("id", tracked.item.getEntityId());
		line.addProperty("n", tracked.item.getItemStack().getAmount());
		motion(line, tracked.item);
		return line;
	}

	private void tickItems() {
		for (var entries = items.values().iterator(); entries.hasNext();) {
			Tracked tracked = entries.next();
			Item item = tracked.item;
			if (!item.isValid()) {
				JsonObject line = line("o-");
				line.addProperty("id", item.getEntityId());
				line.addProperty("fin", "desaparecido");
				put(line);
				entries.remove();
				continue;
			}
			boolean ground = item.isOnGround();
			int amount = item.getItemStack().getAmount();
			Location at = item.getLocation();
			if (ground == tracked.ground && amount == tracked.amount && at.distanceSquared(tracked.logged) < ITEM_STEP * ITEM_STEP) continue;
			tracked.ground = ground;
			tracked.amount = amount;
			tracked.logged = at;
			put(itemState(tracked));
		}
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onBlockDrop(BlockDropItemEvent event) {
		for (Item item : event.getItems()) dropOrigin.put(item.getUniqueId(), Pos.of(event.getBlock()));
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onThrow(PlayerDropItemEvent event) {
		thrown.put(event.getItemDrop().getUniqueId(), event.getPlayer().getName());
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onItemSpawn(ItemSpawnEvent event) {
		appeared(event.getEntity(), null);
	}

	/** Un chunk que vuelve trae sus objetos sin evento de aparición. */
	@EventHandler(priority = EventPriority.MONITOR)
	public void onEntitiesLoad(EntitiesLoadEvent event) {
		for (Entity entity : event.getEntities()) {
			if (entity instanceof Item item && !items.containsKey(item.getEntityId())) appeared(item, "cargado");
		}
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onMerge(ItemMergeEvent event) {
		Item gone = event.getEntity();
		if (items.remove(gone.getEntityId()) == null) return;
		JsonObject line = line("o-");
		line.addProperty("id", gone.getEntityId());
		line.addProperty("fin", "fusion");
		line.addProperty("en", event.getTarget().getEntityId());
		line.addProperty("n", gone.getItemStack().getAmount());
		put(line);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onPickup(EntityPickupItemEvent event) {
		Item item = event.getItem();
		if (!items.containsKey(item.getEntityId())) return;
		boolean whole = event.getRemaining() == 0;
		JsonObject line = line(whole ? "o-" : "o");
		line.addProperty("id", item.getEntityId());
		if (whole) {
			line.addProperty("fin", "recogido");
			items.remove(item.getEntityId());
		} else line.addProperty("n", event.getRemaining());
		line.addProperty("recogidos", item.getItemStack().getAmount() - event.getRemaining());
		if (event.getEntity() instanceof Player player) line.addProperty("jug", player.getName());
		line.addProperty("por", event.getEntity().getEntityId());
		put(line);
	}

	// Entidades vivas.

	private void mob(LivingEntity entity, String phase) {
		mobs.put(entity.getEntityId(), entity);
		mobPositions.put(entity.getEntityId(), entity.getLocation());
		JsonObject line = line("mob");
		line.addProperty("id", entity.getEntityId());
		line.addProperty("tipo", entity.getType().getKey().toString());
		motion(line, entity);
		line.addProperty("fase", phase);
		put(line);
	}

	private void tickMobs() {
		for (var entry : mobs.entrySet()) {
			LivingEntity entity = entry.getValue();
			if (!entity.isValid() || entity.getLocation().equals(mobPositions.get(entry.getKey()))) continue;
			mobPositions.put(entry.getKey(), entity.getLocation());
			JsonObject line = line("mob");
			line.addProperty("id", entry.getKey());
			motion(line, entity);
			put(line);
		}
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onSpawn(CreatureSpawnEvent event) {
		mob(event.getEntity(), "aparece");
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onRemove(EntityRemoveEvent event) {
		Entity entity = event.getEntity();
		String fin = switch (event.getCause()) {
			case PICKUP -> "recogido";
			case MERGE -> "fusion";
			case DESPAWN -> "caducado";
			case DEATH -> "quemado";
			case UNLOAD -> "descargado";
			default -> event.getCause().name().toLowerCase(java.util.Locale.ROOT);
		};
		// Lo recogido y lo fusionado ya se anotó en su evento y no sigue en la lista.
		boolean item = items.remove(entity.getEntityId()) != null;
		if (!item && mobs.remove(entity.getEntityId()) == null) return;
		JsonObject line = line(item ? "o-" : "mob");
		line.addProperty("id", entity.getEntityId());
		// Para un mob, DEATH es morir, no quemarse.
		line.addProperty("fin", item ? fin : event.getCause().name().toLowerCase(java.util.Locale.ROOT));
		put(line);
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onDamage(EntityDamageEvent event) {
		if (!(event.getEntity() instanceof LivingEntity entity)) return;
		JsonObject line = line("dano");
		line.addProperty("id", entity.getEntityId());
		if (entity instanceof Player player) line.addProperty("jug", player.getName());
		line.addProperty("causa", event.getCause().name());
		line.addProperty("n", event.getFinalDamage());
		line.addProperty("vida", entity.getHealth());
		if (event instanceof EntityDamageByEntityEvent by) line.addProperty("por", by.getDamager().getEntityId());
		if (event.isCancelled()) line.addProperty("cancelado", true);
		put(line);
	}

	/** El empujón cambia dónde acaba el jugador y el cliente no sabe de dónde vino. */
	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onKnockback(EntityKnockbackEvent event) {
		JsonObject line = line("dano");
		line.addProperty("id", event.getEntity().getEntityId());
		line.addProperty("causa", "EMPUJON");
		var push = event.getKnockback();
		line.add("vel", decimals(push.getX(), push.getY(), push.getZ()));
		put(line);
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onDeath(EntityDeathEvent event) {
		LivingEntity entity = event.getEntity();
		JsonObject line = line("muerte");
		line.addProperty("id", entity.getEntityId());
		if (entity instanceof Player player) line.addProperty("jug", player.getName());
		Location at = entity.getLocation();
		line.add("pos", decimals(at.getX(), at.getY(), at.getZ()));
		var last = entity.getLastDamageCause();
		if (last != null) line.addProperty("causa", last.getCause().name());
		put(line);
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onJoin(PlayerJoinEvent event) {
		players.remove(event.getPlayer().getName());
		inventory(event.getPlayer(), "entra");
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onQuit(PlayerQuitEvent event) {
		inventory(event.getPlayer(), "sale");
	}

	// Cambios de bloque.

	private void cancelled(String what, Block block, Player player) {
		JsonObject line = line("cancelado");
		line.addProperty("que", what);
		line.add("p", triple(block.getX(), block.getY(), block.getZ()));
		line.addProperty("jug", player.getName());
		put(line);
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onBreak(BlockBreakEvent event) {
		Block block = event.getBlock();
		if (event.isCancelled()) {
			cancelled("break", block, event.getPlayer());
			return;
		}
		// Si cambió sin que el barrido lo viera todavía, `de` sale bien.
		check(Pos.of(block), new Cause("barrido", null), false);
		queueCheck(block, "rotura", event.getPlayer().getName());
		// Al destapar una cara pueden aparecer vetas al lado.
		for (BlockFace face : new BlockFace[] {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
			queueCheck(block.getRelative(face), "barrido", null);
		}
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onPlace(BlockPlaceEvent event) {
		if (event.isCancelled()) {
			cancelled("place", event.getBlock(), event.getPlayer());
			return;
		}
		queueCheck(event.getBlock(), "puesta", event.getPlayer().getName());
		if (event.getBlock().getState(false) instanceof Container) containers.putIfAbsent(Pos.of(event.getBlock()), null);
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onUse(PlayerInteractEvent event) {
		Block block = event.getClickedBlock();
		if (event.getAction() != Action.RIGHT_CLICK_BLOCK || block == null || !(block.getBlockData() instanceof Openable)) return;
		queueCheck(block, "uso", event.getPlayer().getName());
		if (block.getBlockData() instanceof Bisected half) {
			queueCheck(block.getRelative(half.getHalf() == Bisected.Half.TOP ? BlockFace.DOWN : BlockFace.UP), "uso", event.getPlayer().getName());
		}
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onFlow(BlockFromToEvent event) {
		queueCheck(event.getToBlock(), "flujo", null);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onFade(BlockFadeEvent event) {
		queueCheck(event.getBlock(), "cambio", null);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onForm(BlockFormEvent event) {
		queueCheck(event.getBlock(), "formacion", null);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onSpread(BlockSpreadEvent event) {
		queueCheck(event.getBlock(), "propagacion", null);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onBurn(BlockBurnEvent event) {
		queueCheck(event.getBlock(), "fuego", null);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onDecay(LeavesDecayEvent event) {
		queueCheck(event.getBlock(), "hojas", null);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onFalling(EntityChangeBlockEvent event) {
		queueCheck(event.getBlock(), "entidad", null);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onBlockExplode(BlockExplodeEvent event) {
		for (Block block : event.blockList()) queueCheck(block, "explosion", null);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onExplode(EntityExplodeEvent event) {
		for (Block block : event.blockList()) queueCheck(block, "explosion", null);
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onBucketEmpty(PlayerBucketEmptyEvent event) {
		queueCheck(event.getBlock(), "cubo", event.getPlayer().getName());
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onBucketFill(PlayerBucketFillEvent event) {
		queueCheck(event.getBlock(), "cubo", event.getPlayer().getName());
	}
}
