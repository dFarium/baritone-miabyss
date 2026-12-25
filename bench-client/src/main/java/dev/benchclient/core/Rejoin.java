package dev.benchclient.core;

import java.util.Set;

/**
 * Cuándo volver a entrar en el servidor. Solo tras una conexión perdida o un apagado anunciado: cualquier otro motivo,
 * también uno desconocido, es una expulsión y puede ser una decisión del staff. Los tiempos son en milisegundos.
 */
public final class Rejoin {
	public static final long FIRST = 30_000;
	public static final long MAX = 300_000;
	/** Tanto tiempo dentro devuelve la espera al principio. */
	public static final long STABLE = 300_000;

	/** Claves de traducción de 26.3: las pone el cliente al perder la conexión o al no poder conectar, y `vanilla` al apagarse. */
	private static final Set<String> LOST = Set.of("disconnect.timeout", "disconnect.endOfStream", "disconnect.genericReason",
		"disconnect.unknownHost", "multiplayer.disconnect.server_shutdown");

	/** Paper y Cartridge no mandan la clave al apagarse, sino este texto (`shutdown-message` de bukkit.yml). Solo vale exacto. */
	private static final String CLOSED = "Server closed";

	public enum State { OUT, INSIDE, WAITING, CONNECTING, EXPELLED }

	private State state = State.OUT;
	private long delay = FIRST;
	private long since;
	private long due;

	public State state() {
		return state;
	}

	public void joined(long now) {
		state = State.INSIDE;
		since = now;
	}

	/** Salió al menú, o canceló un reintento, a propósito. */
	public void left() {
		state = State.OUT;
		delay = FIRST;
	}

	/** `key` es la clave de traducción del motivo, o null si es texto literal; `text`, lo que se lee. */
	public void disconnected(String key, String text, long now) {
		// Sin haber estado dentro ni estar reintentando no hay a dónde volver.
		if (state != State.INSIDE && state != State.CONNECTING) return;
		if (state == State.INSIDE && now - since >= STABLE) delay = FIRST;
		if (key == null ? !CLOSED.equals(text) : !LOST.contains(key)) {
			state = State.EXPELLED;
			return;
		}
		state = State.WAITING;
		due = now + delay;
		delay = Math.min(delay * 2, MAX);
	}

	/** Verdadero una sola vez, cuando toca conectar. */
	public boolean due(long now) {
		if (state != State.WAITING || now < due) return false;
		state = State.CONNECTING;
		return true;
	}

	/** Segundos que faltan, redondeados hacia arriba. */
	public long secondsLeft(long now) {
		return state == State.WAITING ? Math.max(0, due - now + 999) / 1000 : 0;
	}
}
