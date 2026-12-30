package dev.benchclient.sim.path;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A* sobre casillas, sin romper ni colocar. Movimientos: recto, diagonal al mismo nivel, subir un bloque y bajar o
 * caer hasta `maxFall`; como Baritone con la configuración del worker (sin saltos entre huecos ni diagonales con
 * desnivel). El coste es tiempo, en centésimas de tick. Reutiliza sus arreglos entre búsquedas: no es para varios hilos.
 */
public final class PathFinder {
	public static final int DEFAULT_MAX_FALL = 3;
	/** Casillas abiertas como mucho: acota el tiempo de un destino inalcanzable en una zona enorme. */
	private static final int BUDGET = 120_000;

	/** Corriendo, 0,2806 bloques por tick. */
	private static final int WALK = 356;
	private static final int DIAGONAL = 504;
	/** Lo que añade el salto a un tramo recto. */
	private static final int CLIMB = 400;
	/** Junto a lava o agua solo si no hay otra cosa: un error de inercia cuesta la corrida. */
	private static final int BESIDE_LIQUID = 2000;
	private static final int OPEN_DOOR = 1500;
	/** Cuánto tiene que acercar un tramo parcial para que merezca andarlo: cuatro bloques. */
	private static final int MIN_GAIN = 4 * WALK;

	private static final int[] DX = {1, 0, -1, 0, 1, -1, -1, 1};
	private static final int[] DZ = {0, 1, 0, -1, 1, 1, -1, -1};

	private final Terrain terrain;

	private long[] keys = new long[1024];
	private int[] cost = new int[1024];
	private int[] parent = new int[1024];
	private boolean[] closed = new boolean[1024];
	private int count;
	/** Tabla abierta de clave a nodo (índice + 1). */
	private int[] table = new int[4096];
	private long[] heap = new long[1024];
	private int[] heapNode = new int[1024];
	private int heapSize;

	private Spot goal;
	private int maxFall;
	private int unloaded;
	private List<Spot> avoid;
	private int avoidCost;

	public PathFinder(Terrain terrain) {
		this.terrain = terrain;
	}

	public Route find(Spot from, Spot to, Integer fall) {
		return find(from, to, fall, List.of(), 0);
	}

	/** `avoid` son casillas que se rodean si se puede (otro jugador, un atasco): cuestan `avoidCost` de más. */
	public Route find(Spot from, Spot to, Integer fall, List<Spot> avoid, int avoidCost) {
		this.goal = to;
		this.maxFall = fall == null ? DEFAULT_MAX_FALL : fall;
		this.avoid = avoid;
		this.avoidCost = avoidCost;
		unloaded = 0;
		Route.Failure bad = from.equals(to) ? null : destination(to);
		// Un destino sin cargar no se descarta: se anda hacia él hasta donde se conoce.
		if (bad != null && bad != Route.Failure.DESTINO_SIN_CARGAR) return new Route(List.of(), bad, 0, 0, unloaded, -1);
		count = 0;
		heapSize = 0;
		Arrays.fill(table, 0);

		relax(from.x(), from.y(), from.z(), 0, -1);
		int expanded = 0;
		int edge = -1, edgeLeft = Integer.MAX_VALUE;
		while (heapSize > 0) {
			int node = pop();
			if (closed[node]) continue;
			closed[node] = true;
			long key = keys[node];
			int x = x(key), y = y(key), z = z(key);
			if (x == to.x() && y == to.y() && z == to.z()) return new Route(trace(node), null, cost[node], expanded, unloaded, -1);
			if (++expanded > BUDGET) return new Route(List.of(), Route.Failure.PRESUPUESTO_AGOTADO, 0, expanded, unloaded, -1);
			int before = unloaded;
			expand(node, x, y, z);
			// Al borde de lo cargado: la casilla más cercana al destino desde la que se ve algo sin cargar.
			if (unloaded > before && estimate(x, y, z) < edgeLeft) {
				edge = node;
				edgeLeft = estimate(x, y, z);
			}
		}
		// Solo si acerca de verdad: así cada tramo parcial avanza y un destino encerrado no hace dar vueltas.
		if (edge >= 0 && edgeLeft <= estimate(from.x(), from.y(), from.z()) - MIN_GAIN) {
			return new Route(trace(edge), null, cost[edge], expanded, unloaded, edgeLeft);
		}
		Route.Failure why = bad != null ? bad : unloaded > 0 ? Route.Failure.SIN_CAMINO_CON_HUECOS_SIN_CARGAR : Route.Failure.SIN_CAMINO;
		return new Route(List.of(), why, 0, expanded, unloaded, -1);
	}

	private Route.Failure destination(Spot to) {
		int feet = read(to.x(), to.y(), to.z()), head = read(to.x(), to.y() + 1, to.z()), floor = read(to.x(), to.y() - 1, to.z());
		if (feet == Terrain.UNLOADED || head == Terrain.UNLOADED || floor == Terrain.UNLOADED) return Route.Failure.DESTINO_SIN_CARGAR;
		if (!open(feet) || !open(head)) return Route.Failure.DESTINO_OCUPADO;
		return floor == Terrain.SOLID ? null : Route.Failure.DESTINO_SIN_SUELO;
	}

	private List<Spot> trace(int node) {
		List<Spot> spots = new ArrayList<>();
		for (int at = node; at >= 0; at = parent[at]) spots.add(new Spot(x(keys[at]), y(keys[at]), z(keys[at])));
		Collections.reverse(spots);
		return spots;
	}

	private void expand(int node, int x, int y, int z) {
		int base = cost[node];
		int feet = read(x, y, z), head = read(x, y + 1, z);
		for (int d = 0; d < 4; d++) {
			int nx = x + DX[d], nz = z + DZ[d];
			int nFeet = read(nx, y, nz), nHead = read(nx, y + 1, nz);
			if (open(nFeet) && open(nHead)) {
				int doors = crossing(feet, d) + crossing(head, d) + crossing(nFeet, d ^ 2) + crossing(nHead, d ^ 2);
				int below = read(nx, y - 1, nz);
				if (below == Terrain.SOLID) {
					// Una puerta cerrada se abre; una abierta cuya hoja estorba no se puede cruzar.
					if (doors < 100) relax(nx, y, nz, base + WALK + (doors > 0 ? OPEN_DOOR : 0) + extra(nx, y, nz), node);
				} else if (below == Terrain.AIR && doors == 0) {
					fall(node, nx, y, nz);
				}
			}
			// Subir: hace falta sitio sobre la cabeza para el salto.
			if (read(nx, y, nz) == Terrain.SOLID && read(x, y + 2, z) == Terrain.AIR && read(nx, y + 1, nz) == Terrain.AIR
				&& read(nx, y + 2, nz) == Terrain.AIR && !Terrain.isDoor(feet) && !Terrain.isDoor(head)) {
				relax(nx, y + 1, nz, base + WALK + CLIMB + extra(nx, y + 1, nz), node);
			}
		}
		if (Terrain.isDoor(feet) || Terrain.isDoor(head)) return;
		for (int d = 4; d < 8; d++) {
			int nx = x + DX[d], nz = z + DZ[d];
			// Las dos columnas de los lados, libres: con 0,6 de ancho la esquina se roza.
			if (read(nx, y - 1, nz) == Terrain.SOLID && read(nx, y, nz) == Terrain.AIR && read(nx, y + 1, nz) == Terrain.AIR
				&& corner(nx, y, z) && corner(x, y, nz)) {
				relax(nx, y, nz, base + DIAGONAL + extra(nx, y, nz), node);
			}
		}
	}

	private boolean corner(int x, int y, int z) {
		return read(x, y, z) == Terrain.AIR && read(x, y + 1, z) == Terrain.AIR && read(x, y - 1, z) != Terrain.LIQUID
			&& read(x, y - 1, z) != Terrain.UNLOADED;
	}

	/** La columna de al lado sin suelo: bajar por ella si el aterrizaje es sólido y está dentro de la caída permitida. */
	private void fall(int node, int x, int y, int z) {
		for (int drop = 1; drop <= maxFall; drop++) {
			int below = read(x, y - drop - 1, z);
			if (below == Terrain.SOLID) {
				relax(x, y - drop, z, cost[node] + WALK + fallCost(drop) + extra(x, y - drop, z), node);
				return;
			}
			if (below != Terrain.AIR) return;
		}
	}

	/** Centésimas de tick que tarda la caída, con la gravedad y el roce del juego. */
	static int fallCost(int blocks) {
		double speed = 0, fallen = 0;
		int ticks = 0;
		while (fallen < blocks) {
			speed = (speed + 0.08) * 0.98;
			fallen += speed;
			ticks++;
		}
		return ticks * 100;
	}

	private int extra(int x, int y, int z) {
		int extra = 0;
		for (int d = 0; d < 4; d++) {
			if (read(x + DX[d], y, z + DZ[d]) == Terrain.LIQUID || read(x + DX[d], y - 1, z + DZ[d]) == Terrain.LIQUID) {
				extra = BESIDE_LIQUID;
				break;
			}
		}
		for (int i = 0; i < avoid.size(); i++) {
			Spot spot = avoid.get(i);
			if (spot.x() == x && spot.y() == y && spot.z() == z) return extra + avoidCost;
		}
		return extra;
	}

	/** 0 si la casilla no estorba al cruzar su borde `side`; 1 si hay que abrirla; 100 si no se puede. */
	private static int crossing(int code, int side) {
		if (!Terrain.isDoor(code) || Terrain.side(code) != side) return 0;
		return Terrain.isOpen(code) ? 100 : 1;
	}

	private static boolean open(int code) {
		return code == Terrain.AIR || Terrain.isDoor(code);
	}

	private int read(int x, int y, int z) {
		int code = terrain.at(x, y, z);
		if (code == Terrain.UNLOADED) unloaded++;
		return code;
	}

	/** Tiempo mínimo que puede quedar; nunca de más, para que la ruta sea la más rápida. */
	private int estimate(int x, int y, int z) {
		int dx = Math.abs(goal.x() - x), dz = Math.abs(goal.z() - z), dy = goal.y() - y;
		int flat = Math.max(dx, dz) * WALK + Math.min(dx, dz) * (DIAGONAL - WALK);
		if (dy >= 0) return Math.max(flat, dy * WALK) + dy * CLIMB;
		int drops = (-dy + Math.max(maxFall, 1) - 1) / Math.max(maxFall, 1);
		return Math.max(flat, drops * WALK);
	}

	private void relax(int x, int y, int z, int total, int from) {
		long key = key(x, y, z);
		int mask = table.length - 1;
		int slot = slot(key, mask);
		while (table[slot] != 0 && keys[table[slot] - 1] != key) slot = slot + 1 & mask;
		int node = table[slot] - 1;
		if (node < 0) {
			if (count == keys.length) grow();
			node = count++;
			keys[node] = key;
			closed[node] = false;
			table[slot] = node + 1;
			if (count * 2 > table.length) rehash();
		} else if (closed[node] || cost[node] <= total) {
			return;
		}
		cost[node] = total;
		parent[node] = from;
		int left = estimate(x, y, z);
		// A igual total, primero lo que está más cerca del destino.
		push((long) (total + left) << 32 | left, node);
	}

	private static int slot(long key, int mask) {
		return (int) (key * 0x9E3779B97F4A7C15L >>> 40) & mask;
	}

	private void grow() {
		int size = keys.length * 2;
		keys = Arrays.copyOf(keys, size);
		cost = Arrays.copyOf(cost, size);
		parent = Arrays.copyOf(parent, size);
		closed = Arrays.copyOf(closed, size);
	}

	private void rehash() {
		table = new int[table.length * 2];
		int mask = table.length - 1;
		for (int node = 0; node < count; node++) {
			int slot = slot(keys[node], mask);
			while (table[slot] != 0) slot = slot + 1 & mask;
			table[slot] = node + 1;
		}
	}

	private void push(long priority, int node) {
		if (heapSize == heap.length) {
			heap = Arrays.copyOf(heap, heapSize * 2);
			heapNode = Arrays.copyOf(heapNode, heapSize * 2);
		}
		int at = heapSize++;
		while (at > 0) {
			int up = (at - 1) / 2;
			if (heap[up] <= priority) break;
			heap[at] = heap[up];
			heapNode[at] = heapNode[up];
			at = up;
		}
		heap[at] = priority;
		heapNode[at] = node;
	}

	private int pop() {
		int top = heapNode[0];
		long last = heap[--heapSize];
		int lastNode = heapNode[heapSize];
		int at = 0;
		while (true) {
			int child = at * 2 + 1;
			if (child >= heapSize) break;
			if (child + 1 < heapSize && heap[child + 1] < heap[child]) child++;
			if (heap[child] >= last) break;
			heap[at] = heap[child];
			heapNode[at] = heapNode[child];
			at = child;
		}
		heap[at] = last;
		heapNode[at] = lastNode;
		return top;
	}

	private static long key(int x, int y, int z) {
		return (long) (x & 0x3FFFFFF) << 38 | (long) (z & 0x3FFFFFF) << 12 | (y & 0xFFF);
	}

	private static int x(long key) {
		return (int) (key >> 38);
	}

	private static int y(long key) {
		return (int) (key << 52 >> 52);
	}

	private static int z(long key) {
		return (int) (key << 26 >> 38);
	}
}
