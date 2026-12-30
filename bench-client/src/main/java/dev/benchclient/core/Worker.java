package dev.benchclient.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.List;

/** Elige una sola tarea por tick: así nunca hay dos moviendo al jugador. Ver docs/07-base-worker.md. */
public final class Worker {
	public enum State { MINING, NAVIGATING, DEPOSITING, WAITING, WAITING_FOR_OPERATOR, PAUSED, RETREATING, WAITING_FOR_SAFETY, DEAD }

	private final List<Task> tasks = new ArrayList<>();
	private Task current;
	/** Tarea soltada que todavía está frenando, o null. */
	private Task releasing;
	private boolean paused;
	private State state = State.WAITING;

	/** Para la grabación: qué tarea toma el control y por qué no las demás. */
	private void note(Map<Task, Boolean> asked, Task next, boolean held) {
		Decisions.Builder decision = Decisions.of("tarea", "prioridad@1").en("pausado", paused)
			.en("actual", current == null ? null : current.getClass().getSimpleName()).en("noPuedeSoltar", held);
		int order = 0;
		for (Task task : tasks) {
			Decisions.Candidate candidate = decision.candidate().id("tarea", task.getClass().getSimpleName())
				.score(task.priority().ordinal(), order++);
			if (task == next) decision.chose(candidate);
			else if (!asked.getOrDefault(task, false)) candidate.discard("no quiere");
			else if (paused && task.priority() != Task.Priority.EMERGENCY) candidate.discard("pausado");
			else if (held) candidate.discard("la actual no puede soltar");
		}
		if (next == null) decision.none("ninguna quiere");
		decision.commit();
	}

	public void add(Task task) {
		tasks.add(task);
	}

	public boolean has(Task.Priority priority) {
		return tasks.stream().anyMatch(task -> task.priority() == priority);
	}

	public void pause() {
		paused = true;
	}

	public void resume() {
		paused = false;
	}

	public boolean paused() {
		return paused;
	}

	public State state() {
		return state;
	}

	/** La tarea con el control, o null. */
	public Task current() {
		return current;
	}

	/** Suelta ya la tarea actual, pueda o no: se perdió el permiso de hacerla. */
	public void halt() {
		if (current != null) {
			Decisions.end("tarea", Decisions.End.INTERRUMPIDO, "soltada");
			current.release();
			if (!current.released()) releasing = current;
			current = null;
		}
		state = paused ? State.PAUSED : State.WAITING;
	}

	public void remove(Task task) {
		if (current == task) halt();
		tasks.remove(task);
	}

	/** Ninguna tarea tiene el control ni está todavía frenando. */
	public boolean idle() {
		if (releasing != null && releasing.released()) releasing = null;
		return current == null && releasing == null;
	}

	public void observe() {
		tasks.forEach(Task::observe);
	}

	public void tick() {
		if (releasing != null && !releasing.released()) return;
		releasing = null;
		// Se apunta lo que contestó cada una: preguntar dos veces podría cambiar algo.
		Map<Task, Boolean> asked = Decisions.on() ? new IdentityHashMap<>() : null;
		Task next = tasks.stream().filter(task -> {
				boolean wants = task.wants();
				if (asked != null) asked.put(task, wants);
				return wants;
			})
			// En pausa solo actúa una emergencia.
			.filter(task -> !paused || task.priority() == Task.Priority.EMERGENCY)
			.min(Comparator.comparing(Task::priority)).orElse(null);
		boolean emergency = next != null && next.priority() == Task.Priority.EMERGENCY;
		// La que tiene el control lo conserva hasta que pueda soltarlo; una emergencia no espera.
		boolean held = false;
		if (next != current && current != null && current.wants() && !current.canYield() && !emergency) {
			next = current;
			held = true;
		}
		if (asked != null) note(asked, next, held);
		if (next != current) {
			if (current != null) {
				current.release();
				if (!current.released()) {
					releasing = current;
					current = null;
					state = State.NAVIGATING;
					return;
				}
			}
			current = next;
			if (current != null) current.take();
		}
		if (current == null) {
			state = paused ? State.PAUSED : State.WAITING;
			return;
		}
		current.tick();
		state = current.state();
		if (current.done()) {
			Decisions.end("tarea", Decisions.End.HECHO, null);
			current.release();
			tasks.remove(current);
			current = null;
		}
	}
}
