package dev.benchclient;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.Blocks;

/** Una corrida: espera a que las condiciones sean las pedidas, mide durante la ventana y entrega los ticks. */
final class Run {
	private static final int READY_TIMEOUT_TICKS = 300;
	/** El jugador debe llevar un momento quieto en el suelo: al aterrizar, cliente y servidor pueden discrepar. */
	private static final int SETTLED_TICKS = 10;
	private static final int FLUSH_TICKS = 100;

	private final Control control;
	private final Controller controller;
	private final Path output;
	/** Identifica la corrida: un aviso tardío de otra no debe confundirse con el de esta. */
	private final String id;
	private final long durationNanos;
	private final boolean haste;
	/** Ticks aún sin escribir: se vuelcan cada poco para que un fallo no los pierda. */
	private final List<String> ticks = new ArrayList<>();
	private boolean written;
	private int waited;
	private int settled;
	private long startNanos;
	private boolean started;
	private boolean finished;

	Run(JsonObject message, Control control) {
		this.control = control;
		Area area = area(message.getAsJsonArray("box"));
		haste = message.get("haste").getAsBoolean();
		id = message.get("id").getAsString();
		output = Path.of(message.get("output").getAsString());
		durationNanos = (long) (message.get("seconds").getAsDouble() * 1e9);
		String name = message.get("controller").getAsString();
		controller = switch (name) {
			case "rafaga" -> new BurstController(area, control);
			case "propio" -> message.has("sectors") ? bySectors(area, message)
				: new LaneController(area, message.get("width").getAsInt(), message.get("height").getAsInt());
			case "baritone-base" -> new BaritoneController(area, false);
			case "baritone-ajustado" -> new BaritoneController(area, true);
			default -> throw new IllegalArgumentException("Controlador desconocido: " + name);
		};
	}

	private Controller bySectors(Area area, JsonObject message) {
		List<Area> sectors = message.getAsJsonArray("sectors").asList().stream().map(box -> area(box.getAsJsonArray())).toList();
		int passes = message.get("passes").getAsInt();
		return new LaneController(area, LanePlan.passes(sectors, message.get("width").getAsInt(), message.get("height").getAsInt(), passes),
			area(message.getAsJsonArray("team")), passes, (int) (message.get("pause").getAsDouble() * 20),
			index -> notice("sector", index), index -> notice("pasada", index), index -> notice("piso", index));
	}

	private void notice(String type, int index) {
		JsonObject message = Control.message(type);
		message.addProperty("id", id);
		message.addProperty("index", index);
		control.send(message);
	}

	/** Órdenes del runner a los workers de un equipo. */
	void order(JsonObject message) {
		if (!(controller instanceof LaneController lanes)) return;
		int pass = message.get("pass").getAsInt();
		if (message.get("type").getAsString().equals("repaso")) lanes.allowReview(pass);
		else lanes.allow(pass);
	}

	private static Area area(JsonArray b) {
		return new Area(b.get(0).getAsInt(), b.get(1).getAsInt(), b.get(2).getAsInt(),
			b.get(3).getAsInt(), b.get(4).getAsInt(), b.get(5).getAsInt());
	}

	void before(Minecraft mc) {
		if (mc.player == null || mc.level == null || mc.gameMode == null) throw new IllegalStateException("Fuera del servidor");
		if (mc.getCurrentServer() == null || !mc.getCurrentServer().ip.startsWith("127.0.0.1:")) {
			throw new IllegalStateException("Solo se permite 127.0.0.1");
		}
		if (!started) {
			if (!settled(mc.player)) return;
			started = true;
			BenchClient.SENT.set(0);
			startNanos = System.nanoTime();
			controller.start(mc);
		}
		controller.tick(mc);
	}

	private boolean settled(LocalPlayer player) {
		if (++waited > READY_TIMEOUT_TICKS) throw new IllegalStateException("Las condiciones de inicio no se cumplieron");
		BlockPos below = player.blockPosition().below();
		float progress = Blocks.STONE.defaultBlockState().getDestroyProgress(player, player.level(), below);
		boolean expected = player.level().getBlockState(below).is(Blocks.STONE) && player.onGround()
			&& hasteLevel(player) == (haste ? 2 : 0) && (haste ? progress >= 1 : progress > 0.7 && progress < 1);
		settled = expected ? settled + 1 : 0;
		return settled >= SETTLED_TICKS;
	}

	void after(Minecraft mc) {
		if (!started || mc.player == null || mc.gameMode == null) return;
		long now = System.nanoTime();
		LocalPlayer player = mc.player;
		JsonObject tick = new JsonObject();
		tick.addProperty("tNanos", now);
		JsonArray pos = new JsonArray();
		pos.add(player.getX());
		pos.add(player.getY());
		pos.add(player.getZ());
		tick.add("pos", pos);
		tick.addProperty("onGround", player.onGround());
		tick.addProperty("haste", hasteLevel(player));
		tick.addProperty("destroying", mc.gameMode.isDestroying());
		tick.addProperty("sent", BenchClient.SENT.getAndSet(0));
		tick.addProperty("activity", controller.activity(mc));
		ticks.add(tick.toString());
		boolean complete = controller.finished();
		if (now - startNanos < durationNanos && !complete) {
			if (ticks.size() >= FLUSH_TICKS) flush();
			return;
		}

		controller.stop(mc);
		finished = true;
		flush();
		JsonObject done = Control.message("done");
		done.addProperty("id", id);
		done.addProperty("complete", complete);
		done.addProperty("abandoned", controller.abandoned());
		done.addProperty("startNanos", startNanos);
		done.addProperty("endNanos", now);
		control.send(done);
	}

	private void flush() {
		try {
			Files.write(output, ticks, written ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.CREATE);
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
		written = true;
		ticks.clear();
	}

	private static int hasteLevel(LocalPlayer player) {
		var effect = player.getEffect(MobEffects.HASTE);
		return effect == null ? 0 : effect.getAmplifier() + 1;
	}

	void abort(Minecraft mc) {
		if (!started || finished) return;
		finished = true;
		controller.stop(mc);
		try {
			flush();
		} catch (UncheckedIOException error) {
			BenchClient.LOGGER.warn("No se pudieron guardar los ticks", error);
		}
	}

	boolean finished() {
		return finished;
	}
}
