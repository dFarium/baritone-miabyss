package dev.benchclient;

import dev.benchclient.core.Diffs;
import dev.benchclient.core.Decisions;
import com.google.gson.JsonArray;
import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.goals.GoalBlock;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Unstick;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Lleva al jugador a un punto ya accesible, del mismo piso o de otra altura: Baritone hasta la casilla, sin romper ni colocar nada, y `Walker` el
 * último trecho. Baritone solo tiene objetivo mientras la tarea activa llama aquí; mientras lo tiene, sustituye la
 * entrada del jugador y las teclas de `Walker` no hacen nada.
 */
final class Travel {
	/** A esta distancia del punto se da por llegado. */
	static final double ARRIVE = 0.4;
	/** Desde aquí sigue `Walker`: Baritone llega a una casilla, no a un punto exacto. */
	private static final double NEAR = 1.2;
	private static final int MAX_TICKS = 1200;
	/** Tiempo de más por cada bloque de desnivel: subiendo se va más despacio. */
	private static final int TICKS_PER_LEVEL = 20;
	/** Diferencia de altura que aún cuenta como el mismo sitio. */
	static final double LEVEL = 0.6;

	private final double x;
	private final double y;
	private final double z;
	/** Tope de ticks, fijado en el primero. */
	private int limit;
	private boolean asked;
	/** El último camino de Baritone anotado, y cuántos van. */
	private Object path;
	private int paths;
	/** Baritone ya soltó el control: solo queda el ajuste final. */
	private boolean adjusting;
	private int ticks;
	private final Unstick unstick = new Unstick();
	/** Bloques que se permite caer, o null: los de Baritone (3). */
	private final Integer maxFall;

	Travel(double x, double y, double z) {
		this(x, y, z, null);
	}

	/** Con `maxFall` se baja de un salto hasta esa altura; el daño que haga se acepta. */
	Travel(double x, double y, double z, Integer maxFall) {
		this.maxFall = maxFall;
		this.y = y;
		this.x = x;
		this.z = z;
	}

	/** Un tick de camino; devuelve true al llegar, ya sin teclas pulsadas. El ajuste final en X pasa por `safeX`, si hay excavación. */
	boolean tick(Minecraft mc, LaneController lanes) {
		LocalPlayer player = mc.player;
		Walker.stop(mc);
		Trace.goal(x, y, z);
		if (limit == 0) limit = MAX_TICKS + TICKS_PER_LEVEL * (int) Math.abs(y - player.getY());
		if (++ticks > limit) {
			result("tiempo agotado", Decisions.End.IMPOSIBLE);
			throw new IllegalStateException("No se llegó en " + limit / 20 + " s a " + describe(player));
		}
		double distance = Math.hypot(x - player.getX(), z - player.getZ());
		if (ticks == 1 && Decisions.on()) note(player, distance);
		if (asked && Recording.on()) path();
		if (!adjusting) {
			// Cerca en horizontal no basta: el destino puede estar justo encima o debajo.
			if (distance < NEAR && player.onGround() && Math.abs(y - player.getY()) < LEVEL) {
				adjusting = halt(mc);
			} else if (!asked) {
				configure();
				if (maxFall != null) BaritoneAPI.getSettings().maxFallHeightNoWater.value = maxFall;
				baritone().getCustomGoalProcess().setGoalAndPath(new GoalBlock(Mth.floor(x), Mth.floor(y + 0.01), Mth.floor(z)));
				asked = true;
				Recording.nav("destino", line -> {
					line.add("a", Diffs.point(x, y, z));
					line.add("desde", Diffs.point(player.getX(), player.getY(), player.getZ()));
				});
			} else if (player.onGround() && !baritone().getCustomGoalProcess().isActive() && !baritone().getPathingBehavior().isPathing()) {
				result("sin camino", Decisions.End.IMPOSIBLE);
				throw new IllegalStateException("Baritone no encontró camino a " + describe(player));
			}
			if (!adjusting) return false;
		}
		if (distance < ARRIVE) {
			result("llego", Decisions.End.LLEGO);
			return true;
		}
		double[] aim = unstick.aim(player.getX(), player.getZ(), x, z);
		Walker.towards(mc, lanes == null ? aim[0] : lanes.safeX(mc, aim[0], aim[1]), aim[1]);
		// El destino, no el punto de desatasco que se le pidió a `Walker`.
		Trace.goal(x, y, z);
		return false;
	}

	/** Cancela lo que Baritone tenga en marcha. Devuelve true cuando ya no está en ruta y devolvió las teclas. */
	/** Para la grabación: andar derecho si ya se está al lado, y si no Baritone. */
	private void note(LocalPlayer player, double distance) {
		boolean near = distance < NEAR && player.onGround() && Math.abs(y - player.getY()) < LEVEL;
		Decisions.Builder decision = Decisions.of("ruta", "recta-al-lado@1").from(player.getX(), player.getY(), player.getZ())
			.en("destino", new double[] {x, y, z}).en("distancia", distance).en("desnivel", y - player.getY())
			.en("enSuelo", player.onGround()).en("caidaMaxima", maxFall);
		Decisions.Candidate line = decision.candidate().id("ruta", "recta").score(0);
		Decisions.Candidate baritone = decision.candidate().id("ruta", "baritone").score(1);
		if (near) {
			decision.chose(line);
			baritone.discard("ya está al lado");
		} else {
			decision.chose(baritone);
			line.discard("lejos o a otro nivel");
		}
		decision.commit();
	}

	/** El camino calculado, cada vez que Baritone pone otro. */
	private void path() {
		var found = baritone().getPathingBehavior().getPath().orElse(null);
		if (found == null || found == path) return;
		path = found;
		int number = ++paths;
		Recording.nav("camino", line -> {
			line.addProperty("calculo", number);
			JsonArray positions = new JsonArray();
			found.positions().forEach(p -> positions.add(Diffs.array(p.getX(), p.getY(), p.getZ())));
			line.add("puntos", positions);
		});
	}

	private void result(String outcome, Decisions.End end) {
		Decisions.end("ruta", end, end == Decisions.End.LLEGO ? null : outcome);
		if (asked) Recording.nav("resultado", line -> {
			line.addProperty("resultado", outcome);
			line.addProperty("calculos", paths);
			line.addProperty("ticks", ticks);
		});
	}

	static boolean halt(Minecraft mc) {
		boolean idle = !baritone().getCustomGoalProcess().isActive() && !baritone().getPathingBehavior().isPathing()
			&& mc.player.input instanceof KeyboardInput;
		// A mitad de un movimiento puede negarse: se insiste en cada tick.
		if (!idle) {
			Recording.nav("cancelado", line -> {});
			baritone().getPathingBehavior().cancelEverything();
		}
		return idle;
	}

	/** Baritone tiene una ruta en marcha; solo lectura, para la traza. */
	static boolean pathing() {
		return baritone().getPathingBehavior().isPathing();
	}

	private String describe(LocalPlayer player) {
		return String.format(Locale.ROOT, "%.2f %.2f %.2f desde %.2f %.2f %.2f", x, y, z, player.getX(), player.getY(), player.getZ());
	}

	private static void configure() {
		Settings settings = BaritoneAPI.getSettings();
		settings.allSettings.forEach(Settings.Setting::reset);
		settings.allowBreak.value = false;
		settings.allowPlace.value = false;
		settings.allowInventory.value = false;
		settings.allowParkour.value = false;
		settings.chatControl.value = false;
		settings.logger.value = message -> {};
	}

	private static IBaritone baritone() {
		return BaritoneAPI.getProvider().getPrimaryBaritone();
	}
}
