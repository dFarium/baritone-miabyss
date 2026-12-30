package dev.benchclient;

import dev.benchclient.core.Params;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.benchclient.core.Decisions;
import dev.benchclient.core.Diffs;
import dev.benchclient.core.Lines;
import dev.benchclient.core.Link;
import dev.benchclient.core.Recorder;
import dev.benchclient.core.Trace;
import dev.benchclient.mixin.GameModeAccess;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/**
 * Lee el juego para la grabación completa (docs/20-grabacion.md). Solo observa: no cambia estado, no envía nada y un
 * fallo suyo apaga la grabación, nunca al worker. Apagada, cada gancho no hace nada.
 */
public final class Recording {
	/** Cuánto se graba alrededor del sector, por cada lado. */
	private static final int SECTOR_MARGIN = 8;
	/** Lo que tiene que moverse una entidad para volver a anotarla. */
	private static final double MOVED = 0.05;
	private static final Class<?>[] CONSTANTS = {LaneController.class, WallRepair.class, dev.benchclient.core.Walls.class,
		ItemMemory.class, MineTask.class, DepositTask.class, ConsumeTask.class, SafetyTask.class, VisitTask.class, RampTask.class,
		Travel.class, Miner.class, Walker.class, OrchestratedController.class, ThreatMonitor.class, LanePlan.class,
		dev.benchclient.core.PickChoice.class, dev.benchclient.core.PickSwap.class, dev.benchclient.core.Restock.class,
		dev.benchclient.core.Packs.class, dev.benchclient.core.Compact.class, dev.benchclient.core.Toss.class,
		dev.benchclient.core.Burn.class, dev.benchclient.core.Supplies.class, dev.benchclient.core.Threats.class,
		dev.benchclient.core.Transfer.class, dev.benchclient.core.Flood.class, dev.benchclient.core.Unstick.class,
		dev.benchclient.core.Pace.class, dev.benchclient.core.Deposit.class};

	private static volatile Recording current;

	private record Seen(double x, double y, double z, int count, boolean ground, String type) {}

	/** Caja de bloques con ambos extremos incluidos. */
	private record Zone(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		boolean contains(BlockPos p) {
			return p.getX() >= minX && p.getX() <= maxX && p.getY() >= minY && p.getY() <= maxY && p.getZ() >= minZ && p.getZ() <= maxZ;
		}
	}

	private final Recorder recorder;
	private final Diffs.Fields fields = new Diffs.Fields();
	/** Lo que se mira ahora, por grupo (`sector`, `depot`). */
	private final Map<String, List<Zone>> zones = new LinkedHashMap<>();
	/** Zonas registradas y aún sin volcar. */
	private final Set<Zone> unwritten = new HashSet<>();
	private final Map<BlockState, String> names = new IdentityHashMap<>();
	private final Map<Integer, Seen> entities = new HashMap<>();
	private final Map<Integer, Integer> takers = new HashMap<>();
	private final Map<String, Integer> packets = new LinkedHashMap<>();
	private final Map<Integer, ItemStack> inventory = new HashMap<>();
	private final Map<Integer, ItemStack> window = new HashMap<>();
	private int containerId = -1;
	private BlockPos used;
	private long began;
	private long spent;
	/** El tick de la grabación, desde 0; la cabecera va antes del primero. */
	private int tick = -1;
	private final AbstractAppender appender;

	private Recording(Path file) throws IOException {
		recorder = new Recorder(file, Recorder.CAPACITY, BenchClient.LOGGER::warn);
		appender = new AbstractAppender("grabacion", null, null, true, Property.EMPTY_ARRAY) {
			@Override
			public void append(LogEvent event) {
				if (!event.getLevel().isMoreSpecificThan(Level.WARN)) return;
				recorder.add(Lines.warning(recorder.line("aviso"), event.getLevel().name(), event.getLoggerName(),
					event.getMessage().getFormattedMessage(), event.getThrown()));
			}
		};
	}

	static boolean on() {
		return current != null;
	}

	/** `config`: la orden con la que se arranca; los campos «token…» se quitan. */
	static void start(Path file, JsonObject config, Params params) {
		stop();
		try {
			Recording recording = new Recording(file);
			recording.header(config, params);
			recording.appender.start();
			((org.apache.logging.log4j.core.Logger) LogManager.getRootLogger()).addAppender(recording.appender);
			current = recording;
			Decisions.enable(recording.recorder::add);
			Link.tap = recording::message;
		} catch (IOException | RuntimeException error) {
			BenchClient.LOGGER.warn("No se pudo empezar la grabación", error);
		}
	}

	static void stop() {
		Recording recording = current;
		if (recording == null) return;
		try {
			Decisions.disable();
		} catch (RuntimeException error) {
			BenchClient.LOGGER.warn("No se pudieron cerrar las decisiones", error);
		}
		current = null;
		Link.tap = null;
		((org.apache.logging.log4j.core.Logger) LogManager.getRootLogger()).removeAppender(recording.appender);
		recording.recorder.close();
	}

	private void guard(Runnable action) {
		try {
			action.run();
		} catch (RuntimeException error) {
			BenchClient.LOGGER.warn("La grabación falló y se apaga", error);
			stop();
		}
	}

	private static void with(java.util.function.Consumer<Recording> action) {
		Recording recording = current;
		if (recording == null) return;
		long from = System.nanoTime();
		recording.guard(() -> action.accept(recording));
		recording.spent += System.nanoTime() - from;
	}

	private void header(JsonObject config, Params params) {
		JsonObject line = recorder.line("cab");
		line.addProperty("v", 1);
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			line.addProperty("worker", mc.player.getName().getString());
			line.addProperty("alcanceBloques", mc.player.blockInteractionRange());
			line.addProperty("alcanceEntidades", mc.player.entityInteractionRange());
			line.add("dimensiones", Diffs.point(mc.player.getBbWidth(), mc.player.getBbHeight(), mc.player.getEyeHeight()));
		}
		line.addProperty("juego", SharedConstants.getCurrentVersion().name());
		line.addProperty("compilacion", net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("bench-client")
			.map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("?"));
		line.add("config", Diffs.withoutSecrets(config));
		JsonObject constants = Diffs.constants(CONSTANTS);
		params.values().entrySet().forEach(entry -> constants.add(entry.getKey(), entry.getValue()));
		line.add("constantes", constants);
		recorder.add(line);
	}

	/** Al empezar el tick del worker. */
	static void beforeTick() {
		with(recording -> {
			recording.began = System.nanoTime();
			recording.recorder.tick(++recording.tick);
			Decisions.tick(recording.tick);
		});
	}

	/** Las zonas cuyos bloques interesan desde ahora; cada caja es `{minX, minY, minZ, maxX, maxY, maxZ}`. */
	static void zones(boolean sector, List<int[]> boxes) {
		with(recording -> {
			String group = sector ? "sector" : "depot";
			int margin = sector ? SECTOR_MARGIN : 1;
			List<Zone> now = boxes.stream().map(b -> new Zone(b[0] - margin, b[1] - margin, b[2] - margin,
				b[3] + margin, b[4] + margin, b[5] + margin)).toList();
			List<Zone> before = recording.zones.getOrDefault(group, List.of());
			if (now.equals(before)) return;
			recording.zones.put(group, now);
			// Lo que se deja de mirar no se vuelca; lo que vuelve, sí: pudo cambiar entretanto.
			before.stream().filter(zone -> !now.contains(zone)).forEach(recording.unwritten::remove);
			now.stream().filter(zone -> !before.contains(zone)).forEach(recording.unwritten::add);
			recording.recorder.add(Lines.zones(recording.recorder.line("zonas"), group, now.stream()
				.map(zone -> new int[] {zone.minX, zone.minY, zone.minZ, zone.maxX, zone.maxY, zone.maxZ}).toList()));
		});
	}

	public static void chunk(int chunkX, int chunkZ) {
		with(recording -> recording.zones.values().forEach(list -> list.forEach(zone -> {
			int minX = Math.max(zone.minX, chunkX << 4);
			int minZ = Math.max(zone.minZ, chunkZ << 4);
			int maxX = Math.min(zone.maxX, (chunkX << 4) + 15);
			int maxZ = Math.min(zone.maxZ, (chunkZ << 4) + 15);
			if (minX <= maxX && minZ <= maxZ && !recording.unwritten.contains(zone)) {
				recording.region(new Zone(minX, zone.minY, minZ, maxX, zone.maxY, maxZ), "chunk");
			}
		})));
	}

	private void region(Zone zone, String why) {
		var level = Minecraft.getInstance().level;
		if (level == null) return;
		int width = zone.maxX - zone.minX + 1;
		int depth = zone.maxZ - zone.minZ + 1;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		JsonObject region = Diffs.region(new int[] {zone.minX, zone.minY, zone.minZ}, new int[] {zone.maxX, zone.maxY, zone.maxZ}, index -> {
			pos.set(zone.minX + index % width, zone.minY + index / (width * depth), zone.minZ + index / width % depth);
			// Sin cargar no es aire: no se sabe.
			return level.hasChunkAt(pos) ? name(level.getBlockState(pos)) : "?";
		});
		JsonObject line = recorder.line("region");
		line.addProperty("por", why);
		region.entrySet().forEach(entry -> line.add(entry.getKey(), entry.getValue()));
		recorder.add(line);
	}

	private String name(BlockState state) {
		return names.computeIfAbsent(state, BlockStateParser::serialize);
	}

	/** `por`: prediccion, servidor o rechazo. */
	public static void block(BlockPos pos, BlockState before, BlockState after, String why) {
		if (before == after) return;
		with(recording -> {
			// Lo que se quería romper o poner ya está.
			if (why.equals("prediccion")) Decisions.gone(Choices.ref(pos), Decisions.End.HECHO, null);
			if (recording.zones.values().stream().noneMatch(list -> list.stream().anyMatch(zone -> zone.contains(pos)))) return;
			recording.recorder.add(Lines.block(recording.recorder.line("b"), pos.getX(), pos.getY(), pos.getZ(),
				recording.name(before), recording.name(after), why));
		});
	}

	public static void ack(int sequence) {
		with(recording -> {
			JsonObject line = recording.recorder.line("ack");
			line.addProperty("seq", sequence);
			recording.recorder.add(line);
		});
	}

	public static void took(int item, int player) {
		with(recording -> recording.takers.put(item, player));
	}

	/** Cada paquete enviado: el recuento por tipo y, si es una acción, su línea. */
	public static void sent(Packet<?> packet) {
		with(recording -> {
			synchronized (recording.packets) {
				recording.packets.merge(packet.type().id().getPath(), 1, Integer::sum);
			}
			recording.action(packet);
		});
	}

	private void action(Packet<?> packet) {
		JsonObject line = switch (packet) {
			case ServerboundPlayerActionPacket p -> Lines.action(recorder.line("a"), p.getAction().name().toLowerCase(java.util.Locale.ROOT),
				position(p.getPos()), p.getDirection().getName(), null, p.getSequence());
			case ServerboundUseItemOnPacket p -> {
				used = p.hitResult().getBlockPos();
				yield Lines.action(recorder.line("a"), "usar_en", position(used), p.hitResult().getDirection().getName(), p.hand().name(),
					p.sequence());
			}
			case ServerboundUseItemPacket p -> Lines.action(recorder.line("a"), "usar", null, null, p.hand().name(), p.sequence());
			case ServerboundContainerClickPacket p -> Lines.click(recorder.line("a"), p.containerId(), p.slotNum(), p.buttonNum(),
				p.containerInput().name());
			case ServerboundSetCarriedItemPacket p -> {
				JsonObject carried = Lines.action(recorder.line("a"), "casilla", null, null, null, null);
				carried.addProperty("casilla", p.getSlot());
				yield carried;
			}
			case ServerboundContainerClosePacket p -> Lines.action(recorder.line("a"), "cerrar", null, null, null, null);
			default -> null;
		};
		if (line != null) recorder.add(line);
	}

	private static int[] position(BlockPos pos) {
		return new int[] {pos.getX(), pos.getY(), pos.getZ()};
	}

	/** Al terminar el tick, con lo que dejó. `task`: la que tiene el control. */
	static void afterTick(Minecraft mc, Game game, Controller controller) {
		with(recording -> {
			// Sin `beforeTick` (el tick en que arranca el modo normal) no hay tick que cerrar.
			if (mc.player == null || mc.level == null || recording.began == 0) return;
			long from = System.nanoTime();
			recording.unwritten.forEach(zone -> recording.region(zone, "zona"));
			recording.unwritten.clear();
			recording.entities(mc);
			recording.inventory(mc.player);
			recording.container(mc);
			recording.tickLine(mc, game, controller, from);
		});
		Recording recording = current;
		if (recording != null) recording.spent = 0;
	}

	private void tickLine(Minecraft mc, Game game, Controller controller, long from) {
		LocalPlayer player = mc.player;
		JsonObject now = new JsonObject();
		var motion = player.getDeltaMovement();
		now.add("pos", Diffs.point(player.getX(), player.getY(), player.getZ()));
		now.add("vel", Diffs.point(motion.x, motion.y, motion.z));
		now.addProperty("yaw", Diffs.round(player.getYRot()));
		now.addProperty("pitch", Diffs.round(player.getXRot()));
		var input = player.input.keyPresses;
		JsonArray keys = new JsonArray();
		if (input.forward()) keys.add("adelante");
		if (input.backward()) keys.add("atras");
		if (input.left()) keys.add("izquierda");
		if (input.right()) keys.add("derecha");
		if (input.jump()) keys.add("salto");
		if (input.shift()) keys.add("agachado");
		if (input.sprint()) keys.add("correr");
		now.add("teclas", keys);
		now.addProperty("sprint", player.isSprinting());
		now.addProperty("suelo", player.onGround());
		now.addProperty("choque", player.horizontalCollision);
		now.addProperty("fluido", player.isInLava() ? "lava" : player.isInWater() ? "agua" : "no");
		now.addProperty("mano", player.getInventory().getSelectedSlot());
		if (mc.gameMode != null && mc.gameMode.isDestroying()) {
			GameModeAccess mode = (GameModeAccess) mc.gameMode;
			now.add("parcial", Diffs.array(position(mode.bench$destroyBlockPos())));
			now.addProperty("progreso", Diffs.round(mode.bench$destroyProgress()));
		}
		now.addProperty("vida", player.getHealth());
		now.addProperty("comida", player.getFoodData().getFoodLevel());
		now.addProperty("saturacion", player.getFoodData().getSaturationLevel());
		JsonArray effects = new JsonArray();
		player.getActiveEffects().forEach(effect -> {
			JsonObject entry = new JsonObject();
			entry.addProperty("id", effect.getEffect().getRegisteredName());
			entry.addProperty("nivel", effect.getAmplifier() + 1);
			entry.addProperty("ticks", effect.getDuration());
			effects.add(entry);
		});
		now.add("efectos", effects);
		var info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(player.getUUID());
		now.addProperty("ping", info == null ? -1 : info.getLatency());
		JsonObject counts = new JsonObject();
		synchronized (packets) {
			packets.forEach(counts::addProperty);
			packets.clear();
		}
		now.add("paq", counts);
		if (controller != null) {
			String task = controller.task();
			now.addProperty("tarea", task == null ? "ninguna" : task);
			now.addProperty("activity", controller.activity(game));
			String state = controller.state();
			if (state != null) now.addProperty("state", state);
		}
		if (Trace.on()) now.addProperty("do", Trace.current().text());

		JsonObject line = recorder.line("t");
		line.addProperty("ms", System.currentTimeMillis());
		line.addProperty("gt", mc.level.getGameTime());
		fields.add(line, now);
		long end = System.nanoTime();
		line.addProperty("dur", (end - began) / 1000);
		// Lo gastado por la grabación desde la línea anterior.
		line.addProperty("g", (spent + end - from + Decisions.takeSpent()) / 1000);
		began = 0;
		recorder.add(line);
	}

	private void entities(Minecraft mc) {
		Set<Integer> present = new HashSet<>();
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (entity == mc.player || !(entity instanceof ItemEntity || entity instanceof LivingEntity || entity instanceof Display.ItemDisplay)) continue;
			present.add(entity.getId());
			int count = entity instanceof ItemEntity item ? item.getItem().getCount() : 0;
			Seen before = entities.get(entity.getId());
			if (before != null && before.count == count && before.ground == entity.onGround()
				&& Math.abs(before.x - entity.getX()) < MOVED && Math.abs(before.y - entity.getY()) < MOVED
				&& Math.abs(before.z - entity.getZ()) < MOVED) continue;
			String type = before != null ? before.type : BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
			entities.put(entity.getId(), new Seen(entity.getX(), entity.getY(), entity.getZ(), count, entity.onGround(), type));
			var motion = entity.getDeltaMovement();
			JsonObject line = Lines.entity(recorder.line(before == null ? "e+" : "e"), entity.getId(),
				Diffs.point(entity.getX(), entity.getY(), entity.getZ()), Diffs.point(motion.x, motion.y, motion.z), entity.onGround(),
				entity instanceof ItemEntity ? count : null);
			if (before == null) {
				line.addProperty("tipo", type);
				if (entity instanceof ItemEntity item) line.addProperty("objeto", item.getItem().typeHolder().getRegisteredName());
				if (entity instanceof Display.ItemDisplay display && display.itemRenderState() != null) {
					var model = display.itemRenderState().itemStack().get(net.minecraft.core.component.DataComponents.ITEM_MODEL);
					if (model != null) line.addProperty("modelo", model.toString());
				}
				if (entity instanceof net.minecraft.world.entity.player.Player other) line.addProperty("nombre", other.getName().getString());
			}
			recorder.add(line);
		}
		for (var iterator = entities.keySet().iterator(); iterator.hasNext();) {
			int id = iterator.next();
			if (present.contains(id)) continue;
			iterator.remove();
			Integer taker = takers.get(id);
			int self = mc.player == null ? -1 : mc.player.getId();
			recorder.add(Lines.gone(recorder.line("e-"), id, taker, self));
			boolean own = taker != null && taker == self;
			Decisions.gone("objeto:" + id, own ? Decisions.End.HECHO : Decisions.End.ABANDONO,
				own ? null : taker != null ? "lo recogió otro" : "desapareció");
		}
		takers.clear();
	}

	private void inventory(LocalPlayer player) {
		var items = player.getInventory();
		for (int slot = 0; slot < items.getContainerSize(); slot++) {
			ItemStack stack = items.getItem(slot);
			ItemStack before = inventory.get(slot);
			if (before == null ? stack.isEmpty() : ItemStack.matches(before, stack)) continue;
			inventory.put(slot, stack.copy());
			JsonObject line = recorder.line("inv");
			line.addProperty("casilla", slot);
			item(line, stack);
			recorder.add(line);
		}
	}

	private static void item(JsonObject into, ItemStack stack) {
		Map<String, Integer> enchantments = new LinkedHashMap<>();
		stack.getEnchantments().entrySet().forEach(entry -> enchantments.put(entry.getKey().getRegisteredName(), entry.getIntValue()));
		Lines.item(into, stack.isEmpty() ? null : stack.typeHolder().getRegisteredName(), stack.getCount(),
			Lines.durability(stack.getMaxDamage(), stack.getDamageValue()), enchantments);
	}

	private void container(Minecraft mc) {
		var menu = mc.player.containerMenu;
		int id = menu == mc.player.inventoryMenu ? -1 : menu.containerId;
		if (id != containerId) {
			if (containerId >= 0) {
				JsonObject line = recorder.line("cont");
				line.addProperty("ev", "cierra");
				line.addProperty("ventana", containerId);
				recorder.add(line);
			}
			containerId = id;
			window.clear();
			if (id < 0) return;
			JsonObject line = recorder.line("cont");
			line.addProperty("ev", "abre");
			line.addProperty("ventana", id);
			line.addProperty("tipo", mc.gui.screen() == null ? menu.getClass().getSimpleName()
				: menu.getClass().getSimpleName() + " " + mc.gui.screen().getTitle().getString());
			if (used != null) line.add("p", Diffs.array(position(used)));
			line.addProperty("casillas", menu.slots.size());
			recorder.add(line);
		}
		if (id < 0) return;
		JsonArray changed = new JsonArray();
		for (int slot = 0; slot < menu.slots.size(); slot++) {
			ItemStack stack = menu.slots.get(slot).getItem();
			ItemStack before = window.get(slot);
			if (before == null ? stack.isEmpty() : ItemStack.matches(before, stack)) continue;
			window.put(slot, stack.copy());
			JsonObject entry = new JsonObject();
			entry.addProperty("casilla", slot);
			item(entry, stack);
			changed.add(entry);
		}
		if (changed.isEmpty()) return;
		JsonObject line = recorder.line("cont");
		line.addProperty("ev", "cambia");
		line.addProperty("ventana", id);
		line.add("casillas", changed);
		recorder.add(line);
	}

	/** Desde el hilo de la conexión con el orquestador. */
	private void message(boolean out, JsonObject message) {
		recorder.add(Lines.message(recorder.line("msg"), out, message));
	}

	/** Una línea de un viaje de Baritone; `fill` la completa. */
	static void nav(String event, java.util.function.Consumer<JsonObject> fill) {
		with(recording -> {
			JsonObject line = recording.recorder.line("nav");
			line.addProperty("ev", event);
			fill.accept(line);
			recording.recorder.add(line);
		});
	}
}
