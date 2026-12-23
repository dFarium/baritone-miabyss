package dev.benchprobe;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** La versión de los hechos según el servidor. Solo observa; todo ocurre en el hilo principal. */
public final class BenchProbe extends JavaPlugin implements Listener {
	private static final Gson GSON = new Gson();

	/** Null cuando no hay una corrida en marcha. */
	private Run run;

	private record Run(String name, int startTick, long startNanos, List<JsonObject> events, List<Double> mspt) {}

	@Override
	public void onEnable() {
		getServer().getPluginManager().registerEvents(this, this);
	}

	@Override
	public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
		if (args.length == 2 && args[0].equals("start") && args[1].matches("[\\w.-]+")) {
			if (run != null) {
				sender.sendPlainMessage("error: ya hay una corrida en marcha");
				return true;
			}
			run = new Run(args[1], getServer().getCurrentTick(), System.nanoTime(), new ArrayList<>(), new ArrayList<>());
			sender.sendPlainMessage("ok");
			return true;
		}
		if (args.length == 1 && args[0].equals("stop")) {
			sender.sendPlainMessage(run == null ? "error: no hay ninguna corrida" : finish());
			return true;
		}
		return false;
	}

	/** Guarda los eventos y devuelve el resumen en JSON, para que el runner lo lea por RCON. */
	private String finish() {
		Run done = run;
		run = null;
		List<Double> mspt = done.mspt.stream().sorted().toList();
		JsonObject summary = new JsonObject();
		summary.addProperty("ticks", getServer().getCurrentTick() - done.startTick);
		summary.addProperty("seconds", (System.nanoTime() - done.startNanos) / 1e9);
		summary.addProperty("breaks", done.events.stream()
			.filter(e -> e.get("type").getAsString().equals("break") && !e.get("cancelled").getAsBoolean()).count());
		summary.addProperty("msptP95", mspt.isEmpty() ? 0 : mspt.get((int) ((mspt.size() - 1) * 0.95)));
		summary.addProperty("msptMax", mspt.isEmpty() ? 0 : mspt.getLast());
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
		if (run != null) blockEvent("break", event.getBlock()).addProperty("cancelled", event.isCancelled());
	}

	/** `instant` dice si el servidor también consideró instantánea la rotura. */
	@EventHandler(priority = EventPriority.MONITOR)
	public void onDamage(BlockDamageEvent event) {
		if (run != null) blockEvent("start", event.getBlock()).addProperty("instant", event.getInstaBreak());
	}

	@EventHandler
	public void onTickEnd(ServerTickEndEvent event) {
		if (run != null) run.mspt.add(event.getTickDuration());
	}

	private JsonObject blockEvent(String type, Block block) {
		JsonObject json = new JsonObject();
		json.addProperty("type", type);
		json.addProperty("tick", getServer().getCurrentTick() - run.startTick);
		json.addProperty("tNanos", System.nanoTime());
		JsonArray pos = new JsonArray();
		pos.add(block.getX());
		pos.add(block.getY());
		pos.add(block.getZ());
		json.add("pos", pos);
		json.addProperty("state", block.getType().getKey().toString());
		run.events.add(json);
		return json;
	}
}
