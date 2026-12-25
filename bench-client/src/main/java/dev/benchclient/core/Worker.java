package dev.benchclient.core;

import java.util.ArrayList;
import java.util.Comparator;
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
		Task next = tasks.stream().filter(Task::wants)
			// En pausa solo actúa una emergencia.
			.filter(task -> !paused || task.priority() == Task.Priority.EMERGENCY)
			.min(Comparator.comparing(Task::priority)).orElse(null);
		boolean emergency = next != null && next.priority() == Task.Priority.EMERGENCY;
		// La que tiene el control lo conserva hasta que pueda soltarlo; una emergencia no espera.
		if (next != current && current != null && current.wants() && !current.canYield() && !emergency) next = current;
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
			current.release();
			tasks.remove(current);
			current = null;
		}
	}
}
