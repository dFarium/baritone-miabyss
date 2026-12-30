package dev.benchclient.sim;

/**
 * El servidor devuelve al cliente el «estoy corriendo» que este le mandó un viaje de ida y vuelta antes, y el cliente lo
 * acepta: puede volver a correr, o dejar de hacerlo, sin tocar ninguna tecla (docs/22, «Eco de correr»).
 */
public final class SprintEcho {
	private final DelayLine<Boolean> line;
	/** Lo último que se mandó: solo se avisa al cambiar. */
	private boolean sent;

	/** `roundTrip`: ticks que tarda en volver la respuesta, medidos en las confirmaciones de rotura. */
	public SprintEcho(int roundTrip) {
		line = new DelayLine<>(roundTrip + 1);
	}

	/** Antes del tick: aplica lo que haya llegado. */
	public void receive(long tick, Player player) {
		line.deliver(tick, value -> player.sprinting = value);
	}

	/** Después del tick, con el estado en que quedó. */
	public void send(long tick, boolean sprinting) {
		if (sprinting == sent) return;
		sent = sprinting;
		line.send(tick, sprinting);
	}
}
