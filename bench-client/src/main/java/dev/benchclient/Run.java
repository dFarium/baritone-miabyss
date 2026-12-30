package dev.benchclient;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.benchclient.core.Trace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import dev.benchclient.core.Params;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.Blocks;

/** Una corrida: espera a que las condiciones sean las pedidas, mide durante la ventana y entrega los ticks. */
final class Run {
	private static final int READY_TIMEOUT_TICKS = 300;
	/** El jugador debe llevar un momento quieto en el suelo: al aterrizar, cliente y servidor pueden discrepar. */
	private static final int SETTLED_TICKS = 10;

	private final Control control;
	private final Controller controller;
	private final Path output;
	/** Identifica la corrida: un aviso tardío de otra no debe confundirse con el de esta. */
	private final String id;
	private final long durationNanos;
	private final boolean haste;
	/** Retoma una corrida cortada: no exige piedra bajo los pies. */
	private final boolean resume;
	/** Se vacía en cada tick: si el juego muere, lo escrito no se pierde. */
	private Writer ticks;
	/** Última orden recibida y aún sin anotar en un tick. */
	private String ordered;
	private int waited;
	private int settled;
	private long startNanos;
	private boolean started;
	private boolean finished;
	/** Ticks registrados: `reach` se muestrea uno de cada cinco. */
	private int recorded;

	/** La orden entera, para la cabecera de la grabación. */
	private final JsonObject order;

	/** Lo que el controlador ve y hace. */
	private final Game game;
	Run(JsonObject message, Control control) {
		game = new LiveGame(Minecraft.getInstance());
		if (message.has("parametros")) ((LiveGame) game).params(Params.parse(message.getAsJsonObject("parametros"), false));
		this.control = control;
		order = message;
		// El área del modo orquestado la da la asignación.
		Area area = message.has("box") ? area(message.getAsJsonArray("box")) : null;
		haste = message.get("haste").getAsBoolean();
		id = message.get("id").getAsString();
		output = Path.of(message.get("output").getAsString());
		durationNanos = (long) (message.get("seconds").getAsDouble() * 1e9);
		resume = message.has("resume") && message.get("resume").getAsBoolean();
		String name = message.get("controller").getAsString();
		controller = switch (name) {
			case "rafaga" -> new BurstController(area, control);
			case "propio" -> worker(area, message);
			case "orquestado" -> new OrchestratedController(game, message);
			case "baritone-base" -> new BaritoneController(area, false);
			case "baritone-ajustado" -> new BaritoneController(area, true);
			default -> throw new IllegalArgumentException("Controlador desconocido: " + name);
		};
	}

	private WorkerController worker(Area area, JsonObject message) {
		LaneController lanes = message.has("sectors") ? bySectors(area, message)
			: new LaneController(game.params(), area, LanePlan.of(area, message.get("width").getAsInt(), message.get("height").getAsInt()),
				area, 1, 0, index -> {}, index -> {}, index -> {});
		if (message.has("openings")) {
			lanes.openings(message.getAsJsonArray("openings").asList().stream().map(JsonElement::getAsJsonArray)
				.map(o -> new BlockPos(o.get(0).getAsInt(), area.minY(), o.get(1).getAsInt())).toList());
		}
		DepositTask.Depot depot = null;
		if (message.has("depot")) {
			JsonArray chest = message.getAsJsonObject("depot").getAsJsonArray("chest");
			JsonArray stand = message.getAsJsonObject("depot").getAsJsonArray("stand");
			depot = new DepositTask.Depot(new BlockPos(chest.get(0).getAsInt(), chest.get(1).getAsInt(), chest.get(2).getAsInt()),
				stand.get(0).getAsDouble(), stand.get(1).getAsDouble(), stand.get(2).getAsDouble(),
				// Un solo cofre: recibe de todo.
				dev.benchclient.core.ChestChoice.Category.STONE);
		}
		Path saved = message.has("saved") ? Path.of(message.get("saved").getAsString()) : null;
		return new WorkerController(game, lanes, depot, saved, resume, this::reply);
	}

	private LaneController bySectors(Area area, JsonObject message) {
		List<Area> sectors = message.getAsJsonArray("sectors").asList().stream().map(box -> area(box.getAsJsonArray())).toList();
		int passes = message.get("passes").getAsInt();
		return new LaneController(game.params(), area, LanePlan.passes(sectors, message.get("width").getAsInt(), message.get("height").getAsInt(), passes),
			area(message.getAsJsonArray("team")), passes, (int) (message.get("pause").getAsDouble() * 20),
			index -> notice("sector", index), index -> notice("pasada", index), index -> notice("piso", index));
	}

	private void notice(String type, int index) {
		JsonObject message = Control.message(type);
		message.addProperty("index", index);
		reply(message);
	}

	private void reply(JsonObject message) {
		message.addProperty("id", id);
		control.send(message);
	}

	/** Órdenes del runner a un worker. */
	void order(JsonObject message) {
		if (!(controller instanceof WorkerController worker)) return;
		ordered = message.get("type").getAsString();
		worker.order(message);
	}

	/** Junto a `client-ticks-Wn.jsonl`, como `grabacion-Wn.jsonl`: el runner no necesita saberlo. */
	private static Path recording(Path ticks) {
		String name = ticks.getFileName().toString();
		return ticks.resolveSibling(name.startsWith("client-ticks") ? "grabacion" + name.substring("client-ticks".length()) : "grabacion-" + name);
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
			Trace.enable(true);
			// Sin `grabar`, se graba: el banco solo lo manda en `false` para apagarlo.
			if (!order.has("grabar") || order.get("grabar").getAsBoolean()) Recording.start(recording(output), order, game.params());
			// El área de las corridas sin orquestador; con él, la da cada asignación.
			if (order.has("box")) Recording.zones(true, List.of(order.getAsJsonArray("box").asList().stream()
				.mapToInt(JsonElement::getAsInt).toArray()));
			controller.start(game);
		}
		Trace.begin();
		Recording.beforeTick();
		controller.tick(game);
	}

	private boolean settled(LocalPlayer player) {
		if (++waited > READY_TIMEOUT_TICKS) throw new IllegalStateException("Las condiciones de inicio no se cumplieron");
		BlockPos below = player.blockPosition().below();
		// Al retomar puede haber mineral bajo los pies: basta con que haya suelo.
		if (resume) {
			boolean safe = !player.level().getBlockState(below).getCollisionShape(player.level(), below).isEmpty()
				&& player.onGround() && hasteLevel(player) == (haste ? 2 : 0);
			settled = safe ? settled + 1 : 0;
			return settled >= SETTLED_TICKS;
		}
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
		tick.addProperty("activity", controller.activity(game));
		String state = controller.state();
		if (state != null) tick.addProperty("state", state);
		if (ordered != null) tick.addProperty("order", ordered);
		controller.annotate(tick);
		ordered = null;
		trace(mc, tick);
		record(tick.toString());
		Recording.afterTick(mc, game, controller);
		boolean complete = controller.finished();
		if (now - startNanos < durationNanos && !complete) return;

		controller.stop(game);
		finished = true;
		Recording.stop();
		Trace.enable(false);
		close();
		JsonObject done = Control.message("done");
		done.addProperty("id", id);
		done.addProperty("complete", complete);
		done.addProperty("abandoned", controller.abandoned());
		done.addProperty("startNanos", startNanos);
		done.addProperty("endNanos", now);
		control.send(done);
	}

	/** Los campos de docs/19-traza.md, con lo que dejó el tick ya terminado. */
	private void trace(Minecraft mc, JsonObject tick) {
		var keys = mc.options;
		Trace.finish(keys.keyUp.isDown() || keys.keyDown.isDown() || keys.keyLeft.isDown() || keys.keyRight.isDown() || game.route().pathing());
		Trace.Do state = Trace.current();
		tick.addProperty("do", state.text());
		if (Trace.walk()) tick.addProperty("walk", true);
		int[] block = Trace.block();
		if (block != null) {
			JsonArray at = new JsonArray();
			for (int c : block) at.add(c);
			tick.add("block", at);
		}
		double[] goal = Trace.goal();
		if (goal != null) {
			JsonArray at = new JsonArray();
			for (double c : goal) at.add(Math.round(c * 100) / 100.0);
			tick.add("goal", at);
		}
		if (Trace.item() != null) tick.addProperty("item", Trace.item());
		if (recorded++ % 5 == 0 && !Trace.struck()) {
			Boolean reach = controller.reach(game);
			if (reach != null) tick.addProperty("reach", reach);
		}
		Trace.Choice choice = Trace.takeChoice();
		if (choice != null) {
			JsonObject chosen = new JsonObject();
			chosen.addProperty("of", choice.of());
			chosen.add("to", point(choice.to()));
			chosen.addProperty("n", choice.n());
			JsonArray all = new JsonArray();
			choice.all().forEach(p -> all.add(point(p)));
			chosen.add("all", all);
			tick.add("choice", chosen);
		}
		tick.addProperty("yaw", Math.round(Mth.wrapDegrees(mc.player.getYRot()) * 10) / 10.0);
		tick.addProperty("pitch", Math.round(mc.player.getXRot() * 10) / 10.0);
	}

	/** Las casillas quedan sin decimales. */
	private static JsonArray point(double[] p) {
		JsonArray at = new JsonArray();
		for (double c : p) at.add(c == Math.rint(c) ? (Number) (long) c : (Number) c);
		return at;
	}

	private void record(String line) {
		try {
			if (ticks == null) ticks = Files.newBufferedWriter(output);
			ticks.write(line + "\n");
			ticks.flush();
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
	}

	private void close() {
		if (ticks == null) return;
		try {
			ticks.close();
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
		ticks = null;
	}

	private static int hasteLevel(LocalPlayer player) {
		var effect = player.getEffect(MobEffects.HASTE);
		return effect == null ? 0 : effect.getAmplifier() + 1;
	}

	void abort(Minecraft mc) {
		if (!started || finished) return;
		finished = true;
		Recording.stop();
		Trace.enable(false);
		controller.stop(game);
		try {
			close();
		} catch (UncheckedIOException error) {
			BenchClient.LOGGER.warn("No se pudieron guardar los ticks", error);
		}
	}

	boolean finished() {
		return finished;
	}
}
