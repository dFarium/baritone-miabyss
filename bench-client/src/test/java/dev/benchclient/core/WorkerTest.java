package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkerTest {
	private final List<String> log = new ArrayList<>();

	private final class Fake implements Task {
		private final String name;
		private final Priority priority;
		boolean wants = true;
		boolean canYield = true;
		boolean done;
		boolean released = true;

		Fake(String name, Priority priority) {
			this.name = name;
			this.priority = priority;
		}

		public Priority priority() { return priority; }
		public boolean wants() { return wants; }
		public boolean canYield() { return canYield; }
		public Worker.State state() { return Worker.State.MINING; }
		public void tick() { log.add(name); }
		public void observe() { log.add("ve " + name); }
		public void take() { log.add("toma " + name); }
		public void release() { log.add("suelta " + name); }
		public boolean done() { return done; }
		public boolean released() { return released; }
	}

	private final Worker worker = new Worker();
	private final Fake mining = new Fake("excava", Task.Priority.MINING);
	private final Fake visit = new Fake("visita", Task.Priority.INVENTORY);

	private List<String> tick() {
		log.clear();
		worker.tick();
		return List.copyOf(log);
	}

	@Test
	void haltSueltaAunqueLaTareaNoPuedaYNoQuedaOciosoHastaQueFrena() {
		worker.add(mining);
		tick();
		mining.canYield = false;
		mining.released = false;
		worker.halt();
		assertEquals(false, worker.idle());
		assertEquals(null, worker.current());
		mining.released = true;
		assertEquals(true, worker.idle());
	}

	@Test
	void esperaAQuePuedaSoltarse() {
		worker.add(mining);
		assertEquals(List.of("toma excava", "excava"), tick());
		worker.add(visit);
		mining.canYield = false;
		assertEquals(List.of("excava"), tick());
		mining.canYield = true;
		assertEquals(List.of("suelta excava", "toma visita", "visita"), tick());
	}

	@Test
	void laEmergenciaNoEsperaNiSiquieraEnPausa() {
		worker.add(mining);
		tick();
		mining.canYield = false;
		worker.pause();
		worker.add(new Fake("huye", Task.Priority.EMERGENCY));
		assertEquals(List.of("suelta excava", "toma huye", "huye"), tick());
	}

	@Test
	void pausarYReanudarDosVecesNoCambiaNada() {
		worker.add(mining);
		tick();
		mining.canYield = false;
		worker.pause();
		worker.pause();
		assertEquals(List.of("excava"), tick());
		mining.canYield = true;
		assertEquals(List.of("suelta excava"), tick());
		assertEquals(Worker.State.PAUSED, worker.state());
		assertEquals(List.of(), tick());
		worker.resume();
		worker.resume();
		assertEquals(List.of("toma excava", "excava"), tick());
		assertEquals(Worker.State.MINING, worker.state());
	}

	@Test
	void laEmergenciaNoEsperaAQueLaOtraPuedaSoltarseYTambienActuaEnPausa() {
		worker.add(mining);
		tick();
		mining.canYield = false;
		Fake safety = new Fake("huye", Task.Priority.EMERGENCY);
		worker.add(safety);
		assertEquals(List.of("suelta excava", "toma huye", "huye"), tick());
		worker.pause();
		assertEquals(List.of("huye"), tick());
		safety.wants = false;
		assertEquals(List.of("suelta huye"), tick());
		assertEquals(Worker.State.PAUSED, worker.state());
	}

	@Test
	void nadieActuaHastaQueLaSoltadaTermineDeFrenar() {
		worker.add(mining);
		tick();
		mining.released = false;
		worker.add(visit);
		assertEquals(List.of("suelta excava"), tick());
		assertEquals(List.of(), tick());
		assertEquals(Worker.State.NAVIGATING, worker.state());
		mining.released = true;
		assertEquals(List.of("toma visita", "visita"), tick());
	}

	@Test
	void laTareaTerminadaSeDescartaYTodasSiguenViendo() {
		worker.add(mining);
		tick();
		worker.add(visit);
		log.clear();
		worker.observe();
		assertEquals(List.of("ve excava", "ve visita"), log);
		visit.done = true;
		assertEquals(List.of("suelta excava", "toma visita", "visita", "suelta visita"), tick());
		assertEquals(false, worker.has(Task.Priority.INVENTORY));
		assertEquals(List.of("toma excava", "excava"), tick());
	}
}
