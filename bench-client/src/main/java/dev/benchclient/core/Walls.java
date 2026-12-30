package dev.benchclient.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * El mineral de las paredes de un sector y su parche (docs/11-paredes.md): qué picar, qué tapar y en qué orden, hueco
 * por hueco. No mueve a nadie: quien lo usa hace cada paso, avisa de lo que hizo y vuelve a preguntar sin esperar al
 * servidor: lo que este deshaga reaparece como pendiente. No guarda nada entre corridas: todo hueco a la vista es
 * trabajo pendiente.
 */
public final class Walls {
	public record Pos(int x, int y, int z) {}

	/** Caja con los dos extremos incluidos. */
	public record Cube(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		public boolean contains(Pos p) {
			return p.x >= minX && p.x <= maxX && p.y >= minY && p.y <= maxY && p.z >= minZ && p.z <= maxZ;
		}

		/** Cuántos pasos separan la casilla de la caja. */
		int distance(Pos p) {
			return Math.max(0, Math.max(minX - p.x, p.x - maxX)) + Math.max(0, Math.max(minY - p.y, p.y - maxY))
				+ Math.max(0, Math.max(minZ - p.z, p.z - maxZ));
		}
	}

	/** `HOLE`: sin bloque y se puede poner uno. `SOLID`: cualquier otra cosa, que no se toca. */
	public enum Cell { SOLID, ORE, LOOSE, HOLE, FLUID }

	public interface World {
		Cell cell(Pos p);
	}

	public sealed interface Step {
		record Mine(Pos pos) implements Step {}

		record Fill(Pos pos) implements Step {}

		/** Recoger lo caído; después se avisa con `collected`. */
		record Collect() implements Step {}

		/** Quedan huecos y no hay con qué taparlos. */
		record NeedStone() implements Step {}

		record Done() implements Step {}
	}

	/** Bloques que se sacan de un mismo hueco. */
	static final int CAP = 64;
	/** Más lejos del área que esto no se llega ni con la vista. */
	static final int DEPTH = 6;
	/** Veces que se pide lo mismo en una casilla, contando las que el servidor deshaga. */
	static final int TRIES = 3;

	private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

	private final Cube area;
	private final List<Cube> openings;
	private final List<Pos> surface;
	private final int floor;
	/** Más arriba no se sigue una veta: se alcanza a picar, pero no a tapar, y esa pared ya se dio por hecha. */
	private final int ceiling;
	/** Casillas de fuera vistas abiertas: si ahora tienen grava, cayó dentro. */
	private final Set<Pos> opened = new HashSet<>();
	/** Lo que se ha roto aquí: se tapa aunque no toque el área. */
	private final Set<Pos> mined = new HashSet<>();
	/** Huecos que dieron a un fluido: lo de detrás se deja. */
	private final Set<Pos> flooded = new HashSet<>();
	private final Set<Pos> givenUp = new HashSet<>();
	/** Veces que se pidió romper mineral, y poner piedra, en cada casilla. */
	private final Map<Pos, Integer> breaks = new HashMap<>();
	private final Map<Pos, Integer> places = new HashMap<>();
	/** Las casillas del hueco en curso: se recuerdan así porque al picar y tapar cambia de forma. */
	private final Set<Pos> group = new HashSet<>();
	private boolean toCollect;
	private boolean capped;

	/** `area`: la del proyecto entero; `openings`: accesos que no se tocan. */
	public Walls(Cube sector, Cube area, List<Cube> openings) {
		this.area = area;
		this.openings = List.copyOf(openings);
		surface = surface(sector, area, openings);
		ceiling = Math.min(area.maxY(), sector.maxY() + 1);
		floor = sector.minY() == area.minY() ? area.minY() - 1 : sector.minY();
	}

	/**
	 * Las casillas de pared de un sector: la capa pegada por fuera a la planta del área, a la altura del piso, y el
	 * suelo si es el último. Nunca el techo ni el límite con otro sector.
	 */
	public static List<Pos> surface(Cube sector, Cube area, List<Cube> openings) {
		List<Pos> cells = new ArrayList<>();
		for (int y = sector.minY(); y <= sector.maxY(); y++) {
			for (int z = sector.minZ(); z <= sector.maxZ(); z++) {
				if (sector.minX() == area.minX()) cells.add(new Pos(area.minX() - 1, y, z));
				if (sector.maxX() == area.maxX()) cells.add(new Pos(area.maxX() + 1, y, z));
			}
			for (int x = sector.minX(); x <= sector.maxX(); x++) {
				if (sector.minZ() == area.minZ()) cells.add(new Pos(x, y, area.minZ() - 1));
				if (sector.maxZ() == area.maxZ()) cells.add(new Pos(x, y, area.maxZ() + 1));
			}
		}
		if (sector.minY() == area.minY()) {
			for (int x = sector.minX(); x <= sector.maxX(); x++) {
				for (int z = sector.minZ(); z <= sector.maxZ(); z++) cells.add(new Pos(x, area.minY() - 1, z));
			}
		}
		cells.removeIf(cell -> openings.stream().anyMatch(opening -> opening.contains(cell)));
		return List.copyOf(cells);
	}

	/** La primera casilla de pared con un hueco o con mineral a la vista, o null. Es lo que mira el repaso. */
	public static Pos pending(World world, List<Pos> surface) {
		return surface.stream().filter(p -> world.cell(p) != Cell.SOLID && world.cell(p) != Cell.LOOSE).findFirst().orElse(null);
	}

	public List<Pos> surface() {
		return surface;
	}

	/** La casilla es de un hueco visto: lo que haya dentro es de esta pared. */
	public boolean opened(Pos p) {
		return opened.contains(p);
	}

	/** Algún hueco llegó al tope de 64 y se dejó el resto. */
	public boolean capped() {
		return capped;
	}

	/** Se empezó a romper ese bloque. `ore`: era mineral; la grava que vuelve a caer no cuenta como intento. */
	public void broke(Pos p, boolean ore) {
		if (ore) breaks.merge(p, 1, Integer::sum);
		mined.add(p);
		opened.add(p);
		toCollect = true;
	}

	/** Se pidió poner piedra ahí. */
	public void placed(Pos p) {
		places.merge(p, 1, Integer::sum);
		// Un hueco sin vecinos donde apoyar la piedra se dio por imposible: ahora tiene uno.
		for (int[] side : SIDES) {
			Pos next = new Pos(p.x + side[0], p.y + side[1], p.z + side[2]);
			if (opened.contains(next) && breaks.getOrDefault(next, 0) < TRIES) givenUp.remove(next);
		}
	}

	/** Ya se puso piedra ahí y vuelve a hacer falta. */
	public boolean undone(Pos p) {
		return places.containsKey(p);
	}

	/** No hay desde dónde hacerlo sin salir del área. */
	public void unreachable(Pos p) {
		givenUp.add(p);
	}

	/** Se recogió lo que había: el hueco en curso queda cerrado. */
	public void collected() {
		toCollect = false;
		group.clear();
	}

	/** Como el siguiente, sin preferencia por lo cercano. */
	public Step next(World world, boolean stone) {
		return next(world, stone, new Pos(area.minX, area.minY, area.minZ));
	}

	/** El siguiente paso, con el mundo como está; `stone`: hay piedra para poner; `from`: dónde está quien lo hace. */
	public Step next(World world, boolean stone, Pos from) {
		Scan scan = scan(world);
		// La foto del hueco en curso antes de decidir: decidir la cambia.
		Set<Pos> before = Decisions.on() ? new HashSet<>(group) : null;
		Step step = choose(scan, stone, from);
		if (before != null) note(scan, stone, from, before, step);
		return step;
	}

	private Step choose(Scan scan, boolean stone, Pos from) {
		// El fluido antes que nada.
		Pos fluid = deepest(scan.fluids, scan.depths, from);
		if (fluid != null) return stone ? fill(fluid, scan.fluids, from) : new Step.NeedStone();
		// Un hueco del suelo no se deja abierto: al cruzar el sector se caería en él.
		List<Pos> pits = scan.holes.stream().filter(p -> p.y < area.minY).toList();
		Pos pit = deepest(pits, scan.depths, from);
		if (pit != null && stone) return fill(pit, pits, from);
		grow(scan.cells);
		Step step = inGroup(scan, stone, from);
		if (step != null) return step;
		// El hueco está hecho: se recoge antes de pasar a otro.
		if (toCollect) return new Step.Collect();
		group.clear();
		Set<Pos> waiting = new LinkedHashSet<>(scan.ores);
		if (stone) waiting.addAll(scan.holes);
		Pos near = waiting.stream().filter(p -> !givenUp.contains(p)).min(Comparator.comparingInt(p -> apart(p, from))).orElse(null);
		if (near != null) {
			group.add(near);
			grow(scan.cells);
			return inGroup(scan, stone, from);
		}
		return scan.holes.stream().allMatch(givenUp::contains) ? new Step.Done() : new Step.NeedStone();
	}

	/** Para la grabación: el puntaje sigue el orden de `choose`: fluido, hoyo, el hueco en curso, recoger y otro hueco. */
	private void note(Scan scan, boolean stone, Pos from, Set<Pos> before, Step step) {
		Decisions.Builder decision = Decisions.of("paso", "hueco-a-hueco@1").from(from.x, from.y, from.z)
			.en("piedra", stone).en("porRecoger", toCollect || step instanceof Step.Collect).en("topeAlcanzado", capped);
		Pos target = step instanceof Step.Mine mine ? mine.pos() : step instanceof Step.Fill fill ? fill.pos() : null;
		Set<Pos> all = new LinkedHashSet<>(scan.fluids);
		all.addAll(scan.ores);
		all.addAll(scan.holes);
		int order = 0;
		for (Pos p : all) {
			boolean fluid = scan.fluids.contains(p);
			boolean ore = scan.ores.contains(p);
			boolean pit = !fluid && !ore && p.y < area.minY;
			boolean current = before.contains(p) || group.contains(p);
			int depth = scan.depths.getOrDefault(p, 0);
			Decisions.Candidate candidate = decision.candidate().id("p", new int[] {p.x, p.y, p.z})
				.id("que", fluid ? "fluido" : ore ? "mineral" : "hueco").with("fondo", depth).with("enHueco", current);
			int rank = fluid ? 0 : pit && stone ? 1 : current ? ore ? 2 : 3 : 5;
			if (rank == 2) candidate.score(rank, area.distance(p), apart(p, from), order);
			else if (rank == 5) candidate.score(rank, apart(p, from), order);
			else candidate.score(rank, -depth, apart(p, from), order);
			order++;
			if (p.equals(target)) decision.chose(candidate).ref("bloque:" + p.x + "," + p.y + "," + p.z);
			else if (givenUp.contains(p)) candidate.discard("sin alcance");
			else if (!stone && !ore) candidate.discard("sin piedra");
		}
		if (target == null) decision.none(step.getClass().getSimpleName());
		decision.commit();
	}

	/** Queda algo que picar o tapar; no decide nada. */
	public boolean work(World world) {
		Scan scan = scan(world);
		return !scan.fluids.isEmpty() || Stream.concat(scan.ores.stream(), scan.holes.stream()).anyMatch(p -> !givenUp.contains(p));
	}

	/** El paso que toca dentro del hueco en curso, mineral antes que piedra, o null. */
	private Step inGroup(Scan scan, boolean stone, Pos from) {
		Pos ore = scan.ores.stream().filter(p -> group.contains(p) && !givenUp.contains(p))
			.min(Comparator.<Pos>comparingInt(area::distance).thenComparingInt(p -> apart(p, from))).orElse(null);
		if (ore != null) {
			note("pared", ore, scan.ores, from);
			return new Step.Mine(ore);
		}
		// De dentro afuera.
		Pos hole = stone ? deepest(scan.holes.stream().filter(group::contains).toList(), scan.depths, from) : null;
		return hole == null ? null : fill(hole, scan.holes, from);
	}

	private Step fill(Pos p, Collection<Pos> candidates, Pos from) {
		if (places.getOrDefault(p, 0) >= TRIES) {
			throw new IllegalStateException("El servidor no acepta la piedra en " + p.x + " " + p.y + " " + p.z);
		}
		note("parche", p, candidates, from);
		return new Step.Fill(p);
	}

	/** Extiende el hueco en curso a todo lo pegado a sus casillas, de seis en seis caras. */
	private void grow(Set<Pos> cells) {
		ArrayDeque<Pos> queue = new ArrayDeque<>(group.stream().filter(cells::contains).toList());
		while (!queue.isEmpty()) {
			Pos at = queue.removeFirst();
			for (int[] side : SIDES) {
				Pos next = new Pos(at.x + side[0], at.y + side[1], at.z + side[2]);
				if (cells.contains(next) && group.add(next)) queue.add(next);
			}
		}
	}

	/** Lo que se ve ahora. `holes`: lo que hay que tapar; `cells`: todo lo que forma parte de algún hueco. */
	private record Scan(Set<Pos> ores, Set<Pos> fluids, List<Pos> holes, Set<Pos> cells, Map<Pos, Integer> depths) {}

	private Scan scan(World world) {
		Set<Pos> mine = new LinkedHashSet<>();
		Set<Pos> fluids = new LinkedHashSet<>();
		Set<Pos> holes = new LinkedHashSet<>();
		Set<Pos> seen = new HashSet<>();
		for (Pos start : surface) {
			Cell cell = world.cell(start);
			if (cell == Cell.ORE) mine.add(start);
			if (cell == Cell.SOLID || cell == Cell.ORE || cell == Cell.LOOSE && !opened.contains(start) || !seen.add(start)) continue;
			explore(world, start, seen, mine, fluids, holes);
		}
		// Lo que volvió a aparecer las veces del tope se deja.
		for (Pos p : mine) if (breaks.getOrDefault(p, 0) >= TRIES && world.cell(p) == Cell.ORE) givenUp.add(p);
		mine.removeIf(givenUp::contains);
		// De una cueva que ya estaba solo se tapa la superficie.
		List<Pos> open = holes.stream().filter(p -> !givenUp.contains(p) && (mined.contains(p) || area.distance(p) == 1)).toList();
		Map<Pos, Integer> depths = depths(seen);
		Set<Pos> cells = new HashSet<>(seen);
		cells.addAll(mine);
		return new Scan(mine, fluids, open, cells, depths);
	}

	/** Para la traza: qué se eligió y entre qué. Solo lee. */
	private void note(String of, Pos to, Collection<Pos> candidates, Pos from) {
		if (!Trace.chooses(of, to)) return;
		Trace.choice(of, point(to), candidates.stream().filter(p -> !p.equals(to) && !givenUp.contains(p)).map(Walls::point).toList(),
			from.x, from.y, from.z);
	}

	private static double[] point(Pos p) {
		return new double[] {p.x, p.y, p.z};
	}

	/** Un hueco: lo abierto conectado a esa casilla, fuera del área, con lo que lo rodea. */
	private void explore(World world, Pos start, Set<Pos> seen, Set<Pos> mine, Set<Pos> fluids, Set<Pos> holes) {
		ArrayDeque<Pos> queue = new ArrayDeque<>(List.of(start));
		List<Pos> cells = new ArrayList<>();
		List<Pos> around = new ArrayList<>();
		boolean wet = false;
		while (!queue.isEmpty()) {
			Pos at = queue.removeFirst();
			Cell cell = world.cell(at);
			opened.add(at);
			cells.add(at);
			if (cell == Cell.HOLE) holes.add(at);
			else if (cell == Cell.FLUID) {
				wet = true;
				if (!givenUp.contains(at)) fluids.add(at);
				holes.add(at);
			} else if (cell == Cell.LOOSE || cell == Cell.ORE) around.add(at);
			for (int[] side : SIDES) {
				Pos next = new Pos(at.x + side[0], at.y + side[1], at.z + side[2]);
				if (!outside(next) || seen.contains(next)) continue;
				Cell there = world.cell(next);
				if (there == Cell.ORE) {
					around.add(next);
				} else if (there == Cell.HOLE || there == Cell.FLUID || there == Cell.LOOSE && opened.contains(next)) {
					seen.add(next);
					queue.add(next);
				}
			}
		}
		if (wet) flooded.addAll(cells);
		// Con fluido no se sigue este hueco; el mineral que ya daba al área está apuntado aparte.
		if (cells.stream().anyMatch(flooded::contains)) return;
		if (cells.stream().filter(mined::contains).count() >= CAP) {
			capped |= !around.isEmpty();
			return;
		}
		mine.addAll(around);
	}

	/** Parte de fuera en la que se trabaja: ni el área, ni por encima de ella, ni los accesos. */
	private boolean outside(Pos p) {
		return !area.contains(p) && p.y >= floor && p.y <= ceiling && area.distance(p) <= DEPTH
			&& openings.stream().noneMatch(opening -> opening.contains(p));
	}

	/**
	 * A cuántos pasos de la pared está cada casilla abierta, andando por el propio hueco. No vale la distancia al área: en
	 * una veta que tuerce, tapar primero la más cercana deja la otra encerrada.
	 */
	private Map<Pos, Integer> depths(Set<Pos> cells) {
		Map<Pos, Integer> depths = new HashMap<>();
		ArrayDeque<Pos> queue = new ArrayDeque<>();
		for (Pos p : surface) {
			if (!cells.contains(p)) continue;
			depths.put(p, 0);
			queue.add(p);
		}
		while (!queue.isEmpty()) {
			Pos at = queue.removeFirst();
			for (int[] side : SIDES) {
				Pos next = new Pos(at.x + side[0], at.y + side[1], at.z + side[2]);
				if (!cells.contains(next) || depths.containsKey(next)) continue;
				depths.put(next, depths.get(at) + 1);
				queue.add(next);
			}
		}
		return depths;
	}

	private Pos deepest(Collection<Pos> cells, Map<Pos, Integer> depths, Pos from) {
		return cells.stream().filter(p -> !givenUp.contains(p))
			.min(Comparator.<Pos>comparingInt(p -> -depths.get(p)).thenComparingInt(p -> apart(p, from))).orElse(null);
	}

	private static int apart(Pos a, Pos b) {
		return Math.abs(a.x - b.x) + Math.abs(a.y - b.y) + Math.abs(a.z - b.z);
	}

}
