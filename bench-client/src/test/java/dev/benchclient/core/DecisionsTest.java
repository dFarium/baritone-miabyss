package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.benchclient.core.PickChoice.Pick;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DecisionsTest {
	private final List<JsonObject> lines = new ArrayList<>();

	@BeforeEach
	void on() {
		Decisions.enable(lines::add);
	}

	@AfterEach
	void off() {
		Decisions.disable();
	}

	private List<JsonObject> of(String k) {
		return lines.stream().filter(line -> line.get("k").getAsString().equals(k)).toList();
	}

	/** Lo que exigirá la comprobación: el elegido es el de menor puntaje entre los no descartados. */
	private void assertChosenIsLowest() {
		for (JsonObject line : of("d")) {
			if (line.get("a").isJsonNull()) continue;
			var candidates = line.getAsJsonArray("cand");
			JsonObject chosen = candidates.get(line.get("a").getAsInt()).getAsJsonObject();
			assertTrue(!chosen.has("x"), line.toString());
			for (var each : candidates) {
				JsonObject other = each.getAsJsonObject();
				if (!other.has("x")) assertTrue(compare(chosen, other) <= 0, line.toString());
			}
		}
	}

	private static int compare(JsonObject a, JsonObject b) {
		var left = a.getAsJsonArray("s");
		var right = b.getAsJsonArray("s");
		for (int i = 0; i < left.size(); i++) {
			int order = Double.compare(left.get(i).getAsDouble(), right.get(i).getAsDouble());
			if (order != 0) return order;
		}
		return 0;
	}

	private static void choose(double distance, String chosen) {
		Decisions.Builder decision = Decisions.of("objeto", "mas-cercano@1");
		for (String id : List.of("a", "b")) {
			Decisions.Candidate candidate = decision.candidate().id("id", id).with("distancia", distance).score(id.equals(chosen) ? 0 : 1);
			if (id.equals(chosen)) decision.chose(candidate).ref("objeto:" + id);
		}
		decision.commit();
	}

	@Test
	void writesOnlyWhenTheChoiceChanges() {
		choose(3, "a");
		choose(2, "a");
		assertEquals(1, of("d").size());
		choose(2, "b");
		assertEquals(2, of("d").size());
		assertEquals(1, of("d").get(1).get("previa").getAsInt());
		assertEquals("cambio", of("df").getFirst().get("fin").getAsString());
	}

	@Test
	void everyDecisionEndsOnce() {
		choose(1, "a");
		Decisions.gone("objeto:a", Decisions.End.HECHO, null);
		Decisions.gone("objeto:a", Decisions.End.HECHO, null);
		choose(1, "a");
		Decisions.of("cofre", "x@1").none("no hay").commit();
		Decisions.disable();
		assertEquals(List.of("hecho", "imposible", "interrumpido"), of("df").stream().map(line -> line.get("fin").getAsString()).toList());
		assertEquals(of("d").size(), of("df").size());
	}

	@Test
	void chestsKeepTheRule() {
		ChestChoice chests = new ChestChoice(List.of(ChestChoice.Category.VALUABLES, ChestChoice.Category.STONE, ChestChoice.Category.LAVA,
			ChestChoice.Category.STONE));
		Set<Deposit.Kind> pending = Set.of(Deposit.Kind.values()[0]);
		for (var next = chests.next(pending); next.isPresent() && of("d").size() < 10; next = chests.next(pending)) {
			chests.visited(next.getAsInt(), of("d").size() == 1);
		}
		assertTrue(!of("d").isEmpty());
		assertChosenIsLowest();
	}

	@Test
	void picksKeepTheRule() {
		List<Pick> picks = List.of(new Pick(0, true, 0), new Pick(1, false, 3), new Pick(2, false, 3), new Pick(3, false, 0, 2));
		PickChoice.choose(picks, 2, true, false);
		PickChoice.choose(picks, 0, false, true);
		PickChoice.choose(picks, 3, false, false);
		List<Pick> chest = List.of(new Pick(10, false, 3, 90), new Pick(11, false, 3, 90), new Pick(12, true, 0, 100));
		assertEquals(10, PickSwap.spare(chest, new Pick(1, false, 3, 8)));
		assertEquals(4, of("d").size());
		assertChosenIsLowest();
	}

	@Test
	void wallStepsKeepTheRule() {
		Walls.Cube sector = new Walls.Cube(0, 10, 0, 7, 12, 7);
		Walls walls = new Walls(sector, sector, List.of());
		java.util.Map<Walls.Pos, Walls.Cell> cells = new java.util.HashMap<>();
		cells.put(new Walls.Pos(-1, 10, 2), Walls.Cell.ORE);
		cells.put(new Walls.Pos(-1, 11, 6), Walls.Cell.ORE);
		cells.put(new Walls.Pos(8, 10, 3), Walls.Cell.HOLE);
		cells.put(new Walls.Pos(3, 9, 3), Walls.Cell.HOLE);
		Walls.World world = p -> cells.getOrDefault(p, sector.contains(p) ? Walls.Cell.HOLE : Walls.Cell.SOLID);
		for (int i = 0; i < 20; i++) {
			Walls.Step step = walls.next(world, true, new Walls.Pos(1, 10, 1));
			if (step instanceof Walls.Step.Mine(Walls.Pos p)) {
				walls.broke(p, true);
				cells.put(p, Walls.Cell.HOLE);
			} else if (step instanceof Walls.Step.Fill(Walls.Pos p)) {
				walls.placed(p);
				cells.put(p, Walls.Cell.SOLID);
			} else if (step instanceof Walls.Step.Collect) walls.collected();
			else break;
		}
		assertTrue(of("d").size() > 3);
		assertChosenIsLowest();
	}

	@Test
	void theWorkerRecordsWhyNotTheOthers() {
		Worker worker = new Worker();
		worker.add(task(Task.Priority.MINING, true));
		worker.add(task(Task.Priority.EMERGENCY, false));
		worker.tick();
		JsonObject decision = of("d").getFirst();
		assertEquals("tarea", decision.get("of").getAsString());
		assertEquals("no quiere", decision.getAsJsonArray("cand").get(1).getAsJsonObject().get("x").getAsString());
		assertChosenIsLowest();
	}

	private static Task task(Task.Priority priority, boolean wants) {
		return new Task() {
			@Override
			public Priority priority() {
				return priority;
			}

			@Override
			public boolean wants() {
				return wants;
			}

			@Override
			public boolean canYield() {
				return true;
			}

			@Override
			public Worker.State state() {
				return Worker.State.MINING;
			}

			@Override
			public void tick() {}
		};
	}
}
