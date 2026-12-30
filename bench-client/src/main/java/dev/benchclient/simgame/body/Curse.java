package dev.benchclient.simgame.body;

import java.util.List;

/**
 * La maldición al subir (docs/09): cada 10 bloques de subida acumulada se suman los efectos de la capa; bajar resta sin
 * pasar de cero. Leído de la configuración pública del servidor, sin comprobar en el juego.
 */
public final class Curse {
	public record Dose(String effect, int amplifier, int ticks) {
	}

	/** Capa 1: Hambre III 5 s. */
	public static final List<Dose> LAYER_1 = List.of(new Dose(Effects.HUNGER, 2, 100));
	private static final double STEP = 10;

	private final List<Dose> doses;
	private double climbed;

	public Curse(List<Dose> doses) {
		this.doses = doses;
	}

	/** El cambio de altura de un tick; los saltos de sección del mapa no se cuentan. */
	public void moved(double dy, Effects effects) {
		climbed = Math.max(0, climbed + dy);
		while (climbed >= STEP) {
			climbed -= STEP;
			doses.forEach(d -> effects.extend(d.effect, d.amplifier, d.ticks));
		}
	}
}
