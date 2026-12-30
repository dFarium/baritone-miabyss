package dev.benchclient.sim.dispatch;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Lo de `Planner.cs` y `Ramp.cs` que el reparto necesita. */
public final class Plan {
	public static final int RAMP_LAYER = -1;
	private static final int RAMP_HEIGHT = 3;

	public record Ref(int ix, int iz) {}

	public record Position(int x, int y, int z) {}

	public record Box(Position min, Position max) {}

	private Plan() {}

	public static boolean excavated(String status) {
		return status.equals("mined") || status.equals("verifying") || status.equals("verified");
	}

	/** El propio y los que tocan por un lado un sector excavado al que se llega pasando por excavados. */
	public static Set<Ref> reachable(Map<Ref, String> layer, Ref start) {
		Set<Ref> reachable = new HashSet<>(), visited = new HashSet<>();
		reachable.add(start);
		visited.add(start);
		ArrayDeque<Ref> queue = new ArrayDeque<>(List.of(start));
		while (!queue.isEmpty()) {
			Ref current = queue.poll();
			boolean open = excavated(layer.get(current));
			for (Ref side : new Ref[] {new Ref(current.ix() - 1, current.iz()), new Ref(current.ix() + 1, current.iz()),
				new Ref(current.ix(), current.iz() - 1), new Ref(current.ix(), current.iz() + 1)}) {
				String status = layer.get(side);
				if (status == null) continue;
				if (open) reachable.add(side);
				if (excavated(status) && visited.add(side)) queue.add(side);
			}
		}
		return reachable;
	}

	/** Puntos de la rampa, de arriba abajo. */
	public static List<Position> ramp(Box box, String side) {
		boolean alongX = side.equals("north") || side.equals("south");
		int start = alongX ? box.min().x() : box.min().z();
		int length = alongX ? box.max().x() - box.min().x() + 1 : box.max().z() - box.min().z() + 1;
		int edge = switch (side) {
			case "north" -> box.min().z();
			case "south" -> box.max().z();
			case "west" -> box.min().x();
			default -> box.max().x();
		};
		int outward = side.equals("north") || side.equals("west") ? -1 : 1;
		List<Position> points = new ArrayList<>();
		int[] y = {box.max().y()};
		java.util.function.BiConsumer<Integer, Integer> step = (t, row) -> {
			int along = start + t, across = edge + outward * row;
			if (y[0] >= box.min().y()) points.add(alongX ? new Position(along, y[0], across) : new Position(across, y[0], along));
			y[0]--;
		};
		int position = 0, direction = 1;
		while (y[0] >= box.min().y()) {
			step.accept(position, 1);
			if (position + direction >= 0 && position + direction < length) {
				position += direction;
				continue;
			}
			step.accept(position, 2);
			step.accept(position - direction, 2);
			direction = -direction;
			position += direction;
		}
		return points;
	}

	static Box bounds(List<Position> p) {
		return new Box(
			new Position(p.stream().mapToInt(Position::x).min().orElseThrow(), p.stream().mapToInt(Position::y).min().orElseThrow(),
				p.stream().mapToInt(Position::z).min().orElseThrow()),
			new Position(p.stream().mapToInt(Position::x).max().orElseThrow(),
				p.stream().mapToInt(Position::y).max().orElseThrow() + RAMP_HEIGHT - 1,
				p.stream().mapToInt(Position::z).max().orElseThrow()));
	}
}
