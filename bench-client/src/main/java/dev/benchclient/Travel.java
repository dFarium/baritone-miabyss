package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.core.Diffs;
import dev.benchclient.core.Decisions;
import com.google.gson.JsonArray;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Unstick;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;

/**
 * Lleva al jugador a un punto ya accesible, del mismo piso o de otra altura: Baritone hasta la casilla, sin romper ni colocar nada, y `Walker` el
 * último trecho. Baritone solo tiene objetivo mientras la tarea activa llama aquí; mientras lo tiene, sustituye la
 * entrada del jugador y las teclas de `Walker` no hacen nada.
 */
final class Travel {
	/** A esta distancia del punto se da por llegado. */
	static final double ARRIVE = 0.4;
	/** Desde aquí sigue `Walker`: Baritone llega a una casilla, no a un punto exacto. */
	private double NEAR;
	private int MAX_TICKS;
	/** Tiempo de más por cada bloque de desnivel: subiendo se va más despacio. */
	private int TICKS_PER_LEVEL;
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
	boolean tick(Game mc, LaneController lanes) {
		Params params = mc.params();
		NEAR = params.real("Travel.NEAR");
		MAX_TICKS = params.integer("Travel.MAX_TICKS");
		TICKS_PER_LEVEL = params.integer("Travel.TICKS_PER_LEVEL");
		Game.Body player = mc.player();
		Walker.stop(mc);
		Trace.goal(x, y, z);
		if (limit == 0) limit = MAX_TICKS + TICKS_PER_LEVEL * (int) Math.abs(y - player.getY());
		if (++ticks > limit) {
			result(mc, "tiempo agotado", Decisions.End.IMPOSIBLE);
			throw new IllegalStateException("No se llegó en " + limit / 20 + " s a " + describe(player));
		}
		double distance = Math.hypot(x - player.getX(), z - player.getZ());
		if (ticks == 1 && Decisions.on()) note(mc, player, distance);
		if (asked && !adjusting) mc.route().follow();
		if (asked && Recording.on()) path(mc);
		if (!adjusting) {
			// Cerca en horizontal no basta: el destino puede estar justo encima o debajo.
			// Con algo en medio, como una puerta cerrada, la ruta es quien la abre; ya terminada, se ajusta igual.
			if (distance < NEAR && player.onGround() && Math.abs(y - player.getY()) < LEVEL
				&& (asked && !mc.route().active() || clear(mc, player))) {
				adjusting = halt(mc);
			} else if (!asked) {
				mc.route().go(new BlockPos(Mth.floor(x), Mth.floor(y + 0.01), Mth.floor(z)), maxFall);
				asked = true;
				Recording.nav("destino", line -> {
					line.add("a", Diffs.point(x, y, z));
					line.add("desde", Diffs.point(player.getX(), player.getY(), player.getZ()));
				});
			} else if (player.onGround() && !mc.route().active()) {
				result(mc, "sin camino", Decisions.End.IMPOSIBLE);
				String who = mc.route().name().equals("baritone") ? "Baritone" : "El buscador propio";
				throw new IllegalStateException(who + " no encontró camino a " + describe(player));
			}
			if (!adjusting) return false;
		}
		if (distance < ARRIVE) {
			result(mc, "llego", Decisions.End.LLEGO);
			return true;
		}
		double[] aim = unstick.aim(player.getX(), player.getZ(), x, z);
		Walker.towards(mc, lanes == null ? aim[0] : lanes.safeX(mc, aim[0], aim[1]), aim[1]);
		// El destino, no el punto de desatasco que se le pidió a `Walker`.
		Trace.goal(x, y, z);
		return false;
	}

	/** Nada corta el paso en línea recta hasta el destino. El último trozo no cuenta: puede acabar pegado a un cofre. */
	private boolean clear(Game mc, Game.Body player) {
		double dx = x - player.getX(), dz = z - player.getZ(), length = Math.hypot(dx, dz);
		for (double walked = 0.2; walked < length - ARRIVE; walked += 0.2) {
			double ax = player.getX() + dx * walked / length, az = player.getZ() + dz * walked / length;
			if (!mc.level().noBlockCollision(new AABB(ax - 0.3, player.getY() + 0.01, az - 0.3, ax + 0.3, player.getY() + 1.79, az + 0.3))) return false;
		}
		return true;
	}

	/** Cancela lo que Baritone tenga en marcha. Devuelve true cuando ya no está en ruta y devolvió las teclas. */
	/** Para la grabación: andar derecho si ya se está al lado, y si no Baritone. */
	private void note(Game mc, Game.Body player, double distance) {
		boolean near = distance < NEAR && player.onGround() && Math.abs(y - player.getY()) < LEVEL;
		Decisions.Builder decision = Decisions.of("ruta", "recta-al-lado@1").from(player.getX(), player.getY(), player.getZ())
			.en("destino", new double[] {x, y, z}).en("distancia", distance).en("desnivel", y - player.getY())
			.en("enSuelo", player.onGround()).en("caidaMaxima", maxFall);
		Decisions.Candidate line = decision.candidate().id("ruta", "recta").score(0);
		Decisions.Candidate baritone = decision.candidate().id("ruta", mc.route().name()).score(1);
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
	private void path(Game mc) {
		Object found = mc.route().path();
		if (found == null || found == path) return;
		path = found;
		int number = ++paths;
		Recording.nav("camino", line -> {
			line.addProperty("calculo", number);
			JsonArray positions = new JsonArray();
			mc.route().positions(found).forEach(p -> positions.add(Diffs.array(p.getX(), p.getY(), p.getZ())));
			line.add("puntos", positions);
		});
	}

	private void result(Game mc, String outcome, Decisions.End end) {
		Decisions.end("ruta", end, end == Decisions.End.LLEGO ? null : outcome);
		if (asked) Recording.nav("resultado", line -> {
			line.addProperty("resultado", outcome);
			line.addProperty("calculos", paths);
			line.addProperty("ticks", ticks);
			mc.route().describe(line);
		});
	}

	static boolean halt(Game mc) {
		boolean idle = mc.route().idle();
		// A mitad de un movimiento puede negarse: se insiste en cada tick.
		if (!idle) {
			Recording.nav("cancelado", line -> {});
			mc.route().cancel();
		}
		return idle;
	}

	private String describe(Game.Body player) {
		return String.format(Locale.ROOT, "%.2f %.2f %.2f desde %.2f %.2f %.2f", x, y, z, player.getX(), player.getY(), player.getZ());
	}
}
