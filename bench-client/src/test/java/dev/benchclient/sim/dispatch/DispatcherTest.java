package dev.benchclient.sim.dispatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.benchclient.core.AssignedWork;
import dev.benchclient.core.Link;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DispatcherTest {
	private long now;

	private Dispatcher dispatcher(int columns, int height, int active, List<JsonObject> log) {
		Plan.Box box = new Plan.Box(new Plan.Position(0, 0, 0), new Plan.Position(16 * columns - 1, height - 1, 31));
		return new Dispatcher(Dispatcher.Options.DEFAULT,
			new Dispatcher.Project(1, box, 5, 16, active, null, 100, 100, null), () -> now, log::add);
	}

	/** El código real del worker contra el reparto en memoria: entrega cada sector tras un rato. */
	@Test
	void realAssignedWorkFinishesEveryFloorInOrder() {
		List<JsonObject> log = new ArrayList<>();
		Dispatcher d = dispatcher(4, 10, 8, log);
		LocalHub hub = new LocalHub(d, Dispatcher.Options.DEFAULT, () -> now);
		Map<AssignedWork, LocalLink> workers = new HashMap<>();
		Map<AssignedWork, Long> since = new HashMap<>();
		for (long id = 1; id <= 3; id++) {
			d.addWorker(id, "W" + id);
			LocalLink link = hub.connect(id, 100);
			workers.put(new AssignedWork(link, () -> now * 1_000_000), link);
		}
		List<Integer> floors = new ArrayList<>();
		for (; now < 600_000 && !d.status().equals("completed"); now += 50) {
			hub.tick();
			workers.forEach((work, link) -> {
				for (Link.Event e; (e = link.poll()) != null;) work.receive(e);
				AssignedWork.Assignment a = work.assignment();
				if (a == null) since.remove(work);
				else if (now - since.computeIfAbsent(work, k -> now) >= 3_000) {
					floors.add(a.layer());
					work.completed(1280, true);
					since.remove(work);
				}
				work.update(true);
			});
		}
		assertEquals("completed", d.status());
		assertEquals(floors.stream().sorted().toList(), floors);
		// 8 sectores por piso, excavados y repasados, en 2 pisos.
		assertEquals(32, floors.size());
		assertTrue(log.size() > 10);
	}

	@Test
	void anExpiredLeaseGoesBackAndTheOldMessageIsStillValidUntilSomeoneTakesIt() {
		Dispatcher d = dispatcher(1, 5, 1, new ArrayList<>());
		d.addWorker(1, "W1");
		d.addWorker(2, "W2");
		assertEquals(1, d.dispatch(List.of(1L, 2L)).size());
		now = 14_999;
		d.sweep();
		assertTrue(d.dispatch(List.of(2L)).isEmpty());
		now = 15_000;
		d.sweep();
		assertEquals(2, d.dispatch(List.of(2L)).get(0).worker());
		JsonObject done = new JsonObject();
		done.addProperty("blocksCleared", 10);
		assertEquals("stale_assignment", d.handle(1, "a", 1, "TaskCompleted", done, 1L, 1).reason());
		assertNull(d.handle(2, "b", 1, "TaskCompleted", done, 2L, 2).reason());
		assertNull(d.handle(2, "b", 1, "TaskCompleted", done, 2L, 2).reason());
	}

	@Test
	void aDirtyVerifyReworksAndTheReworkRechecksNeighbours() {
		Dispatcher d = dispatcher(1, 5, 2, new ArrayList<>());
		d.addWorker(1, "W1");
		d.addWorker(2, "W2");
		List<Long> both = List.of(1L, 2L);
		List<Dispatcher.Notice> first = d.dispatch(both);
		int n = 0;
		for (Dispatcher.Notice a : first) complete(d, a, true, n++);
		List<Dispatcher.Notice> verify = d.dispatch(both);
		assertEquals("verify", verify.get(0).body().get("kind").getAsString());
		complete(d, verify.get(0), true, n++);
		complete(d, verify.get(1), false, n++);
		Dispatcher.Notice rework = d.dispatch(both).get(0);
		assertEquals("mine", rework.body().get("kind").getAsString());
		complete(d, rework, true, n++);
		List<Dispatcher.Notice> again = d.dispatch(both);
		assertEquals(2, again.size());
		for (Dispatcher.Notice a : again) complete(d, a, true, n++);
		assertEquals("completed", d.status());
	}

	private static void complete(Dispatcher d, Dispatcher.Notice a, boolean clean, int n) {
		JsonObject body = new JsonObject();
		body.addProperty("blocksCleared", 1);
		body.addProperty("clean", clean);
		assertNull(d.handle(a.worker(), "m" + n, n + 1, "TaskCompleted", body, a.assignment(), a.generation()).reason());
	}
}
