package dev.benchclient.simgame.body;

/**
 * Vida, daño, caída, muerte y reaparición, en el servidor. Un {@link #tick} por tick. Sin armadura ni absorción.
 */
public final class Health {
	public static final float MAX = 20;
	/** Tras un golpe, durante 10 ticks solo entra lo que supere al anterior. */
	private static final int HIT_COOLDOWN = 10;

	private float health;
	private float lastHit;
	private int cooldown;
	private double fallen;
	/** Causa de la muerte sin recoger, o null. */
	private String died;

	public Health(float health) {
		this.health = health;
	}

	public float health() {
		return health;
	}

	public boolean dead() {
		return health <= 0;
	}

	public void tick() {
		if (cooldown > 0) cooldown--;
	}

	public void heal(float amount) {
		if (!dead()) health = Math.min(MAX, health + amount);
	}

	/**
	 * Devuelve lo que se perdió. `exhaustion` es el cansancio del tipo de daño (0,1 los golpes y la lava; 0 la caída y el
	 * hambre), y solo cuenta si algo entra.
	 */
	public float hurt(float amount, float exhaustion, String cause, Hunger hunger) {
		if (dead() || amount <= 0) return 0;
		float taken = amount;
		if (cooldown > 0) {
			if (amount <= lastHit) return 0;
			taken = amount - lastHit;
		} else {
			cooldown = HIT_COOLDOWN;
		}
		lastHit = amount;
		hunger.exhaust(exhaustion);
		health = Math.max(0, health - taken);
		if (dead()) died = cause;
		return taken;
	}

	/** El `/kill` del banco: sin enfriamiento. */
	public void kill(String cause) {
		if (dead()) return;
		health = 0;
		died = cause;
	}

	/** El cambio de altura de un tick: cayendo se acumula y al tocar suelo hace daño a partir de 3 bloques. */
	public float moved(double dy, boolean onGround, boolean inFluid, Hunger hunger) {
		if (inFluid) fallen = 0;
		else if (dy < 0) fallen -= dy;
		if (!onGround) return 0;
		int damage = (int) Math.floor(fallen + 1.0E-6 - 3);
		fallen = 0;
		return damage > 0 ? hurt(damage, 0, "fall", hunger) : 0;
	}

	/** De qué murió desde la última consulta, o null. */
	public String died() {
		String cause = died;
		died = null;
		return cause;
	}

	/** Vida, comida y efectos de nuevo. El inventario lo decide la regla `keep_inventory`, fuera de aquí. */
	public void respawn(Hunger hunger, Effects effects) {
		health = MAX;
		lastHit = 0;
		cooldown = 0;
		fallen = 0;
		died = null;
		hunger.respawn();
		effects.clear();
	}
}
