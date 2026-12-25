package dev.benchclient.core;

/**
 * Si el juego ha pasado a otro mundo sin que nadie lo pidiera (docs/18). La huella es la dimensión y la semilla cifrada
 * del paquete de entrada: dos servidores con la misma semilla no se distinguen.
 */
public final class WorldWatch {
	private record Print(String dimension, long seed) {}

	private Object connection;
	private Print last;

	/**
	 * Un paquete de entrada. `automatic`: el worker está volviendo a entrar solo; si no, es una entrada a mano y
	 * renueva la huella. Un segundo paquete en la misma conexión es un cambio de servidor.
	 */
	public boolean login(Object connection, String dimension, long seed, boolean automatic) {
		Print print = new Print(dimension, seed);
		boolean changed = connection == this.connection || automatic && last != null && !last.equals(print);
		this.connection = connection;
		last = print;
		return changed;
	}
}
