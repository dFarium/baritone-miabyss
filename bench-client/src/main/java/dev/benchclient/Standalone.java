package dev.benchclient;

import com.google.gson.JsonObject;
import dev.benchclient.core.Trace;
import com.mojang.blaze3d.platform.InputConstants;
import dev.benchclient.core.Rejoin;
import dev.benchclient.core.WorkerFile;
import dev.benchclient.core.WorldWatch;
import dev.benchclient.mixin.DisconnectedScreenAccess;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.CommonPlayerSpawnInfo;

/**
 * El worker en un juego normal, con `config/worker.json` en vez del runner (docs/18): arranca solo al entrar, se suelta
 * con F8 y vuelve a entrar si se pierde la conexión.
 */
public final class Standalone {
	/** Ticks quieto en el suelo antes de empezar, y lo más que se espera por ello. */
	private static final int SETTLED_TICKS = 10;
	private static final int SETTLE_LIMIT_TICKS = 100;

	private final Path state;
	/** El nombre se guarda en options.txt como `key_<nombre>:<tecla>`: no puede llevar dos puntos. */
	private final KeyMapping key = new KeyMapping("Worker - soltar o tomar el control", InputConstants.KEY_F8, KeyMapping.Category.MISC);
	/** Null si el archivo no sirve; entonces `problem` dice por qué. */
	private final WorkerFile file;
	private final String problem;
	private final Rejoin rejoin = new Rejoin();
	private final WorldWatch world = new WorldWatch();
	/** Soltado porque el juego pasó a otro mundo; lo borra F8. */
	private boolean moved;
	private OrchestratedController controller;
	/** Soltado con F8, o detenido por un error: hasta que se pulse F8. */
	private boolean released;
	/** Baritone puede negarse a cancelar a mitad de un movimiento: se insiste. */
	private boolean halting;
	private boolean inside;
	private boolean elsewhere;
	private ServerData server;
	private DisconnectedScreen seen;
	private int waited;
	private int settled;

	private final Game game;
	Standalone(Path config, Path state) {
		this.state = state;
		WorkerFile read = null;
		String failure = null;
		try {
			read = WorkerFile.parse(Files.readString(config));
		} catch (IOException error) {
			failure = "no se pudo leer (" + error.getClass().getSimpleName() + ")";
		} catch (IllegalArgumentException error) {
			failure = error.getMessage();
		}
		file = read;
		game = read != null && read.ownRoutes() ? new LiveGame(Minecraft.getInstance(), true) : new LiveGame(Minecraft.getInstance());
		problem = failure;
		if (problem != null) BenchClient.LOGGER.error("config/worker.json: {}", problem);
	}

	public KeyMapping key() {
		return key;
	}

	void tick(Minecraft mc) {
		while (key.consumeClick()) toggle(mc);
		if (halting && mc.player != null) halting = !Travel.halt(game);
		long now = System.nanoTime() / 1_000_000;
		Screen screen = mc.gui.screen();
		boolean playing = mc.player != null && mc.level != null && mc.gameMode != null;
		if (screen instanceof DisconnectedScreen disconnected && disconnected != seen) {
			seen = disconnected;
			stop(mc);
			inside = false;
			Component reason = ((DisconnectedScreenAccess) disconnected).bench$details().reason();
			String code = reason.getContents() instanceof TranslatableContents text ? text.getKey() : null;
			rejoin.disconnected(code, reason.getString(), now);
			BenchClient.LOGGER.info("Desconectado ({}): {}", code == null ? "texto literal" : code, rejoin.state());
		}
		if (!playing) {
			if (inside) {
				inside = false;
				stop(mc);
			}
			if (screen instanceof TitleScreen || screen instanceof JoinMultiplayerScreen) {
				elsewhere = false;
				rejoin.left();
			}
			if (!released && rejoin.due(now)) reconnect(mc);
			return;
		}
		if (!inside) entered(mc, now);
		if (elsewhere || released || file == null) return;
		try {
			if (!local(mc.getCurrentServer())) throw new IllegalStateException("Solo se permite 127.0.0.1");
			if (controller == null) start(mc);
			else {
				if (file.record()) {
					Trace.begin();
					Recording.beforeTick();
				}
				controller.tick(game);
			}
		} catch (Throwable error) {
			BenchClient.LOGGER.error("El worker falló y queda desactivado hasta pulsar F8", error);
			released = true;
			stop(mc);
			say(mc, "Worker detenido por un error: " + error.getMessage() + " (F8 para reintentar)");
		}
	}

	/** Cada paquete de entrada en un mundo; el respawn y el cambio de dimensión usan otro. */
	public void login(ClientPacketListener listener, CommonPlayerSpawnInfo spawn) {
		if (!world.login(listener.getConnection(), spawn.dimension().identifier().toString(), spawn.seed(),
			rejoin.state() == Rejoin.State.CONNECTING)) return;
		Minecraft mc = Minecraft.getInstance();
		released = true;
		moved = true;
		stop(mc);
		BenchClient.LOGGER.warn("El juego pasó a otro mundo: el worker se suelta hasta pulsar F8");
		say(mc, "Worker suelto: el juego cambió de mundo (F8 para volver a tomarlo)");
	}

	private void entered(Minecraft mc, long now) {
		inside = true;
		waited = 0;
		settled = 0;
		server = mc.getCurrentServer();
		elsewhere = !local(server);
		if (elsewhere) {
			rejoin.left();
			say(mc, "Worker inactivo: solo actúa en un servidor 127.0.0.1:puerto");
			return;
		}
		rejoin.joined(now);
		if (file == null) say(mc, "Worker inactivo: config/worker.json: " + problem);
	}

	private void start(Minecraft mc) {
		// Recién entrado puede no haber suelo todavía; si no llega a haberlo (nadando, muerto) se empieza igual.
		settled = mc.player.onGround() ? settled + 1 : 0;
		if (++waited < SETTLE_LIMIT_TICKS && settled < SETTLED_TICKS) return;
		BenchClient.tune(mc);
		// Un daño o una muerte de cuando estaba suelto no son del worker.
		BenchClient.died = null;
		BenchClient.hurtBy = -1;
		controller = new OrchestratedController(game, file.orchestrator(), file.token(), state);
		if (file.record()) {
			// La traza da el estado fino de cada tick.
			Trace.enable(true);
			JsonObject config = new JsonObject();
			config.addProperty("orchestrator", file.orchestrator());
			Recording.start(state.resolveSibling("grabaciones").resolve("grabacion-" + System.currentTimeMillis() + ".jsonl"), config, game.params());
		}
		controller.start(game);
	}

	/** Al terminar el tick, para la grabación. */
	void afterTick(Minecraft mc) {
		if (controller == null || !Recording.on() || mc.player == null) return;
		Trace.finish(mc.options.keyUp.isDown() || mc.options.keyDown.isDown() || mc.options.keyLeft.isDown()
			|| mc.options.keyRight.isDown() || game.route().pathing());
		Recording.afterTick(mc, game, controller);
	}

	private void toggle(Minecraft mc) {
		released = !released;
		moved = false;
		if (released) stop(mc);
		waited = 0;
		settled = 0;
		BenchClient.LOGGER.info(released ? "Control suelto con F8" : "Control devuelto con F8");
	}

	/** Suelta teclas, ventana, Baritone y la conexión con el orquestador. */
	private void stop(Minecraft mc) {
		if (controller == null) return;
		OrchestratedController stopping = controller;
		controller = null;
		Recording.stop();
		Trace.enable(false);
		halting = true;
		try {
			stopping.stop(game);
		} catch (Throwable error) {
			BenchClient.LOGGER.warn("No se pudo soltar todo", error);
		}
		BenchClient.holdingUse = false;
	}

	private void reconnect(Minecraft mc) {
		BenchClient.LOGGER.info("Volviendo a entrar en {}", server.ip);
		ConnectScreen.startConnecting(new JoinMultiplayerScreen(new TitleScreen()), mc, ServerAddress.parseString(server.ip), server, false, null);
	}

	/** El mismo bloqueo que `Run`. */
	private static boolean local(ServerData server) {
		return server != null && server.ip.startsWith("127.0.0.1:");
	}

	private static void say(Minecraft mc, String text) {
		mc.gui.hud.getChat().addClientSystemMessage(Component.literal(text));
	}

	/** El texto en pantalla, o null. */
	private String status() {
		if (rejoin.state() == Rejoin.State.EXPELLED) return "Worker: fuera, expulsado";
		if (released) return moved ? "Worker: suelto, cambió el mundo (F8)" : "Worker: suelto (F8)";
		if (rejoin.state() == Rejoin.State.WAITING) {
			return "Worker: volviendo a entrar en " + rejoin.secondsLeft(System.nanoTime() / 1_000_000) + " s";
		}
		if (!inside) return null;
		if (elsewhere) return "Worker: inactivo (solo 127.0.0.1)";
		return file == null ? "Worker: worker.json no válido" : "Worker: activo";
	}

	public void draw(GuiGraphicsExtractor graphics) {
		String text = status();
		if (text != null) graphics.text(Minecraft.getInstance().font, text, 4, 4, 0xFFFFFFFF);
	}
}
