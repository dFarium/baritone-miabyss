package dev.benchclient.simgame.body;

/**
 * La lava. Un objeto aguanta 5 de vida y pierde 4 en cada tick que la toca: desaparece en el segundo. Al jugador le
 * quita 4 como mucho cada 10 ticks y lo deja ardiendo 15 s, a 1 por segundo (esto último sin comprobar).
 */
public final class Lava {
	/** Alto de una fuente, sobre el suelo de su casilla. */
	public static final double SOURCE_HEIGHT = 8.0 / 9;
	public static final float DAMAGE = 4;
	public static final int ITEM_HEALTH = 5;
	public static final int BURN_TICKS = 300;

	/** Un objeto: guarda su vida. */
	public static final class Burning {
		private int health = ITEM_HEALTH;

		/** Un tick de contacto; true si desaparece. */
		public boolean touch() {
			health = (int) (health - DAMAGE);
			return health <= 0;
		}
	}

	private Lava() {
	}

	/** El roce dentro de la lava, sobre la velocidad {vx, vy, vz}, en vez de la gravedad. */
	public static void drag(double[] velocity) {
		velocity[0] *= 0.95F;
		if (velocity[1] < 0.06F) velocity[1] += 5.0E-4F;
		velocity[2] *= 0.95F;
	}
}
