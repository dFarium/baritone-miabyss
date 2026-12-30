package dev.benchclient.sim.path;

import dev.benchclient.sim.Keys;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Lleva a un `Body` por la ruta de `PathFinder`, una llamada a `follow` por tick. Responde a lo mismo que se le pregunta
 * hoy a Baritone: go, follow, active, idle, cancel, pathing, path y positions.
 */
public final class PathFollower {
	/** Lo que se decidió en un cálculo, para los registros. */
	public record Computation(String reason, Spot from, Spot goal, Route route) {
	}

	private static final double HALF = 0.3;
	/** Ticks sin acercarse antes de dar por atascado el camino. */
	private static final int STUCK_TICKS = 30;
	private static final int MAX_STUCK = 3;
	/** Casillas que se intentan atajar en línea recta. */
	private static final int LOOKAHEAD = 12;
	private static final int DOOR_WAIT = 10;
	private static final int STUCK_COST = 10_000;
	private static final int PLAYER_COST = 4_000;

	private final Terrain terrain;
	private final Body body;
	private final PathFinder finder;
	private final Consumer<Computation> log;

	private Spot goal;
	private Integer maxFall;
	private Route route;
	private Route.Failure failure;
	private int next;
	/** El tramo recto en curso se salta casillas: hay que vigilar el suelo de toda la línea. */
	private boolean shortcut;
	private double best;
	private int still;
	private int stucks;
	private int ticks;
	private int doorWait;
	private final List<Spot> blocked = new ArrayList<>();
	private Spot dodged;

	public PathFollower(Terrain terrain, Body body) {
		this(terrain, body, computation -> {});
	}

	public PathFollower(Terrain terrain, Body body, Consumer<Computation> log) {
		this.terrain = terrain;
		this.body = body;
		this.log = log;
		finder = new PathFinder(terrain);
	}

	/** `maxFall` null es la caída normal, de 3. El camino se calcula en el primer `follow` con los pies en el suelo. */
	public void go(Spot goal, Integer maxFall) {
		this.goal = goal;
		this.maxFall = maxFall;
		route = null;
		failure = null;
		stucks = 0;
		doorWait = 0;
		blocked.clear();
		dodged = null;
	}

	public boolean active() {
		return goal != null;
	}

	/** Sin objetivo no toca las teclas. */
	public boolean idle() {
		return goal == null;
	}

	public void cancel() {
		goal = null;
		route = null;
	}

	public boolean pathing() {
		return route != null;
	}

	/** El último cálculo válido: otro objeto en cada cálculo, o null. */
	public Object path() {
		return route;
	}

	public List<Spot> positions(Object path) {
		return ((Route) path).spots();
	}

	/** Por qué se abandonó el último destino, o null. */
	public Route.Failure failure() {
		return failure;
	}

	public void follow() {
		if (goal == null) return;
		ticks++;
		boolean ground = body.onGround();
		String reason = route == null ? "destino" : !valid() ? "mundo-cambio" : ground && strayed() ? "fuera-de-ruta"
			: ground && crowded() ? "jugador" : null;
		if (reason != null) {
			// En el aire no hay desde dónde calcular.
			if (!ground) {
				stop();
				return;
			}
			if (!compute(reason)) return;
		}
		advance();
		if (next >= route.spots().size()) {
			// Al final de un tramo parcial, lo que antes faltaba ya debería estar cargado.
			if (route.partial()) {
				if (!compute("frontera")) return;
			} else {
				stop();
				goal = null;
				route = null;
				return;
			}
		}
		if (doorWait > 0) doorWait--;
		if (door()) {
			stop();
			return;
		}
		if (stuck()) {
			if (++stucks > MAX_STUCK) {
				fail(Route.Failure.ATASCADO);
				return;
			}
			blocked.add(route.spots().get(next));
			if (!compute("atasco")) return;
			if (next >= route.spots().size()) return;
		}
		steer();
	}

	private void stop() {
		body.drive(Keys.NONE, body.yaw());
	}

	private void fail(Route.Failure why) {
		stop();
		failure = why;
		goal = null;
		route = null;
	}

	private boolean compute(String reason) {
		Spot from = feet();
		List<Spot> avoid = new ArrayList<>(blocked);
		for (double[] other : body.others()) avoid.add(new Spot(floor(other[0]), floor(other[1] + 0.2), floor(other[2])));
		Route found = finder.find(from, goal, maxFall, avoid, blocked.isEmpty() ? PLAYER_COST : STUCK_COST);
		log.accept(new Computation(reason, from, goal, found));
		if (!found.found()) {
			fail(found.failure());
			return false;
		}
		route = found;
		next = 0;
		shortcut = false;
		// La casilla de partida ya se pisa: no hace falta volver a su centro si la siguiente está a la vista.
		if (found.spots().size() > 1) {
			Spot second = found.spots().get(1);
			if (second.y() != from.y() || clear(second)) next = 1;
		}
		smooth();
		restart();
		return true;
	}

	/** La casilla con suelo que sostiene al jugador: al borde de un bloque, el centro puede estar sobre el vacío. */
	private Spot feet() {
		int y = floor(body.y() + 0.2);
		Spot chosen = null;
		double closest = Double.MAX_VALUE;
		for (int x = floor(body.x() - HALF); x <= floor(body.x() + HALF); x++) {
			for (int z = floor(body.z() - HALF); z <= floor(body.z() + HALF); z++) {
				if (terrain.at(x, y - 1, z) != Terrain.SOLID || !open(terrain.at(x, y, z))) continue;
				double distance = Math.hypot(x + 0.5 - body.x(), z + 0.5 - body.z());
				if (distance < closest) {
					closest = distance;
					chosen = new Spot(x, y, z);
				}
			}
		}
		return chosen != null ? chosen : new Spot(floor(body.x()), y, floor(body.z()));
	}

	private void restart() {
		best = Double.MAX_VALUE;
		still = 0;
	}

	private boolean valid() {
		List<Spot> spots = route.spots();
		for (int i = Math.max(next, 1); i < Math.min(next + 3, spots.size()); i++) {
			Spot spot = spots.get(i);
			if (terrain.at(spot.x(), spot.y() - 1, spot.z()) != Terrain.SOLID || !open(terrain.at(spot.x(), spot.y(), spot.z()))
				|| !open(terrain.at(spot.x(), spot.y() + 1, spot.z()))) return false;
		}
		return !shortcut || ticks % 4 != 0 || !body.onGround() || next >= spots.size() || clear(spots.get(next));
	}

	/** Lejos del tramo que toca: una caída no prevista o un empujón. */
	private boolean strayed() {
		List<Spot> spots = route.spots();
		if (next >= spots.size()) return false;
		Spot to = spots.get(next), from = spots.get(Math.max(next - 1, 0));
		if (Math.abs(body.y() - to.y()) > 0.7 && Math.abs(body.y() - from.y()) > 0.7) return true;
		// Con atajo el tramo no pasa por la casilla anterior.
		if (shortcut) return false;
		double ax = from.x() + 0.5, az = from.z() + 0.5, dx = to.x() + 0.5 - ax, dz = to.z() + 0.5 - az;
		double length = dx * dx + dz * dz;
		double along = length == 0 ? 0 : Math.clamp(((body.x() - ax) * dx + (body.z() - az) * dz) / length, 0, 1);
		return Math.hypot(body.x() - ax - dx * along, body.z() - az - dz * along) > 1.5;
	}

	/** Otro jugador en el camino de los próximos pasos: se busca cómo rodearlo, una vez por cada casilla que pise. */
	private boolean crowded() {
		List<double[]> others = body.others();
		if (others.isEmpty() || next >= route.spots().size()) return false;
		Spot to = route.spots().get(next);
		double dx = to.x() + 0.5 - body.x(), dz = to.z() + 0.5 - body.z();
		double length = Math.hypot(dx, dz);
		if (length < 1e-3) return false;
		for (double[] other : others) {
			double along = ((other[0] - body.x()) * dx + (other[2] - body.z()) * dz) / length;
			double across = Math.abs((other[0] - body.x()) * dz - (other[2] - body.z()) * dx) / length;
			if (along <= 0 || along > Math.min(length + 0.5, 3) || across > 0.7 || Math.abs(other[1] - body.y()) >= 1) continue;
			Spot spot = new Spot(floor(other[0]), floor(other[1] + 0.2), floor(other[2]));
			if (spot.equals(dodged)) continue;
			dodged = spot;
			return true;
		}
		return false;
	}

	private void advance() {
		List<Spot> spots = route.spots();
		int before = next;
		while (next < spots.size() && reached(next)) next++;
		if (next != before) {
			shortcut = false;
			smooth();
			restart();
		}
	}

	private boolean reached(int index) {
		List<Spot> spots = route.spots();
		Spot spot = spots.get(index);
		if (!body.onGround() || Math.abs(body.y() - spot.y()) > 0.2) return false;
		double distance = Math.hypot(spot.x() + 0.5 - body.x(), spot.z() + 0.5 - body.z());
		if (index == spots.size() - 1) return distance < 0.35;
		// Tras un salto o una caída basta con haber aterrizado en la casilla.
		if (index > 0 && spots.get(index - 1).y() != spot.y() && floor(body.x()) == spot.x() && floor(body.z()) == spot.z()) return true;
		return distance < 0.35;
	}

	/** Apunta a la casilla más lejana del mismo nivel a la que se puede ir derecho. */
	private void smooth() {
		List<Spot> spots = route.spots();
		if (next >= spots.size()) return;
		int y = floor(body.y() + 0.2);
		if (spots.get(next).y() != y || next > 0 && spots.get(next - 1).y() != y) return;
		int chosen = next;
		for (int i = next + 1; i < Math.min(next + LOOKAHEAD, spots.size()) && spots.get(i).y() == y; i++) {
			if (clear(spots.get(i))) chosen = i;
		}
		if (chosen != next) {
			next = chosen;
			shortcut = true;
		}
	}

	/** La caja del jugador puede ir en línea recta hasta el centro de la casilla: hueco, suelo y nada líquido al lado. */
	private boolean clear(Spot to) {
		double dx = to.x() + 0.5 - body.x(), dz = to.z() + 0.5 - body.z();
		int steps = (int) Math.ceil(Math.hypot(dx, dz) / 0.2);
		int y = to.y();
		for (int i = 1; i <= steps; i++) {
			double px = body.x() + dx * i / steps, pz = body.z() + dz * i / steps;
			for (int x = floor(px - HALF - 0.05); x <= floor(px + HALF + 0.05); x++) {
				for (int z = floor(pz - HALF - 0.05); z <= floor(pz + HALF + 0.05); z++) {
					if (terrain.at(x, y, z) != Terrain.AIR || terrain.at(x, y + 1, z) != Terrain.AIR
						|| terrain.at(x, y - 1, z) != Terrain.SOLID) return false;
				}
			}
			if (besideLiquid(floor(px), y, floor(pz))) return false;
		}
		return true;
	}

	private boolean besideLiquid(int x, int y, int z) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if (terrain.at(x + dx, y, z + dz) == Terrain.LIQUID || terrain.at(x + dx, y - 1, z + dz) == Terrain.LIQUID) return true;
			}
		}
		return false;
	}

	/** Una puerta cerrada en el borde que toca cruzar: se abre y se espera a verla abierta. */
	private boolean door() {
		List<Spot> spots = route.spots();
		if (next == 0) return false;
		Spot from = spots.get(next - 1), to = spots.get(next);
		if (from.y() != to.y() || Math.abs(to.x() - from.x()) + Math.abs(to.z() - from.z()) != 1) return false;
		int side = to.x() > from.x() ? Terrain.EAST : to.x() < from.x() ? Terrain.WEST : to.z() > from.z() ? Terrain.SOUTH : Terrain.NORTH;
		Spot door = closed(from, side) ? from : closed(to, side ^ 2) ? to : null;
		if (door == null || Math.hypot(door.x() + 0.5 - body.x(), door.z() + 0.5 - body.z()) > 2) return false;
		if (doorWait == 0) {
			body.openDoor(door);
			doorWait = DOOR_WAIT;
		}
		return true;
	}

	private boolean closed(Spot spot, int side) {
		int code = terrain.at(spot.x(), spot.y(), spot.z());
		return Terrain.isDoor(code) && !Terrain.isOpen(code) && Terrain.side(code) == side;
	}

	private boolean stuck() {
		Spot to = route.spots().get(next);
		double left = Math.hypot(to.x() + 0.5 - body.x(), to.z() + 0.5 - body.z()) + Math.abs(to.y() - body.y());
		if (left < best - 0.05) {
			best = left;
			still = 0;
			return false;
		}
		return ++still > STUCK_TICKS && body.onGround();
	}

	private void steer() {
		List<Spot> spots = route.spots();
		Spot to = spots.get(next);
		Spot from = next == 0 ? null : spots.get(next - 1);
		double tx = to.x() + 0.5, tz = to.z() + 0.5;
		double vx = body.vx(), vz = body.vz();
		boolean ground = body.onGround();
		boolean rising = from != null && to.y() > from.y() && body.y() < to.y() - 0.01;
		boolean dropping = from != null && to.y() < from.y();

		if (dropping && !ground) {
			// En el aire: se corrige hacia donde se va a aterrizar, no hacia donde se está.
			double carry = carry(body.y() - to.y());
			double ex = tx - body.x() - vx * carry, ez = tz - body.z() - vz * carry;
			if (Math.hypot(ex, ez) < 0.15) stop();
			else press(ex, ez, false, false);
			return;
		}
		if (rising) {
			int ax = to.x() - from.x(), az = to.z() - from.z();
			double across = ax != 0 ? body.z() - tz : body.x() - tx;
			double along = (tx - body.x()) * ax + (tz - body.z()) * az;
			if (ground && Math.abs(across) > 0.2) {
				// Desalineado, el salto engancha la esquina: primero al eje del escalón.
				press(from.x() + 0.5 - body.x() - vx, from.z() + 0.5 - body.z() - vz, false, false);
				return;
			}
			press(tx - body.x() - (ground ? vx : 0), tz - body.z() - (ground ? vz : 0), false, ground && along < 1.3);
			return;
		}
		// Descontando lo que la inercia recorre sola, las curvas y la llegada salen sin pasarse.
		double ex = tx - body.x() - vx * 1.2, ez = tz - body.z() - vz * 1.2;
		double distance = Math.hypot(tx - body.x(), tz - body.z());
		if (dropping) {
			// Al borde despacio: corriendo, la caída se pasa de la casilla.
			if ((vx * (tx - body.x()) + vz * (tz - body.z())) / Math.max(distance, 1e-6) > 0.06) stop();
			else press(ex, ez, false, false);
			return;
		}
		boolean last = next == spots.size() - 1;
		if (Math.hypot(ex, ez) < (last ? 0.1 : 0.02)) {
			stop();
			return;
		}
		boolean nextDrops = next + 1 < spots.size() && spots.get(next + 1).y() < to.y();
		boolean sprint = distance > (last || nextDrops ? 1.6 : 0.8) && !besideLiquid(floor(body.x()), to.y(), floor(body.z()));
		press(ex, ez, sprint, false);
	}

	private void press(double dx, double dz, boolean sprint, boolean jump) {
		float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
		body.drive(new Keys(true, false, false, false, jump, sprint), yaw);
	}

	/** Cuántas veces la velocidad actual se recorre en horizontal antes de caer `height` bloques. */
	private static double carry(double height) {
		double speed = 0, fallen = 0, factor = 1, sum = 0;
		for (int i = 0; i < 40 && fallen < height; i++) {
			speed = (speed + 0.08) * 0.98;
			fallen += speed;
			sum += factor;
			factor *= 0.91;
		}
		return sum;
	}

	private static boolean open(int code) {
		return code == Terrain.AIR || Terrain.isDoor(code);
	}

	private static int floor(double value) {
		return (int) Math.floor(value);
	}
}
