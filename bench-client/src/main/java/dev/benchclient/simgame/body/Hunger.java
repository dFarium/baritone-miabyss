package dev.benchclient.simgame.body;

/**
 * Comida, saturación y cansancio del jugador, con las reglas del servidor (docs/22). Los movimientos y las roturas se
 * apuntan cuando el servidor los recibe; {@link #tick} va una vez por tick del servidor. Una instancia por jugador.
 */
public final class Hunger {
	/** Lo que devuelve {@link #tick} sobre la vida. */
	public record Change(float heal, float damage) {
		static final Change NONE = new Change(0, 0);
	}

	public enum Difficulty { PEACEFUL, EASY, NORMAL, HARD }

	private int food;
	private float saturation;
	private float exhaustion;
	private int timer;
	private final Difficulty difficulty;

	public Hunger(int food, float saturation, float exhaustion, Difficulty difficulty) {
		this.food = food;
		this.saturation = saturation;
		this.exhaustion = exhaustion;
		this.difficulty = difficulty;
	}

	public int food() {
		return food;
	}

	public float saturation() {
		return saturation;
	}

	public float exhaustion() {
		return exhaustion;
	}

	/** Por encima de 6 se puede correr. */
	public boolean canSprint() {
		return food > 6;
	}

	public void exhaust(float amount) {
		exhaustion = Math.min(exhaustion + amount, 40);
	}

	/** Un bloque picado con la herramienta adecuada. */
	public void mined() {
		exhaust(0.005F);
	}

	/**
	 * Lo que se movió en un paquete. Solo cansa correr por el suelo, contado en centímetros enteros; andar, agacharse y
	 * caer no. Agua y nado no se modelan.
	 */
	public void moved(double dx, double dz, boolean onGround, boolean sprinting) {
		if (!onGround || !sprinting) return;
		int cm = Math.round((float) Math.sqrt(dx * dx + dz * dz) * 100);
		if (cm > 0) exhaust(0.1F * cm * 0.01F);
	}

	public void jumped(boolean sprinting) {
		exhaust(sprinting ? 0.2F : 0.05F);
	}

	/** El efecto Hambre, una vez por tick mientras dure. */
	public void hungerEffect(int amplifier) {
		exhaust(0.005F * (amplifier + 1));
	}

	/** `saturationGain` es la del alimento, ya calculada (pan: 5 y 6). */
	public void eat(int nutrition, float saturationGain) {
		food = Math.clamp(food + nutrition, 0, 20);
		saturation = Math.clamp(saturation + saturationGain, 0, food);
	}

	public void respawn() {
		food = 20;
		saturation = 5;
		exhaustion = 0;
		timer = 0;
	}

	public Change tick(float health, float maxHealth) {
		if (exhaustion > 4) {
			exhaustion -= 4;
			if (saturation > 0) saturation = Math.max(saturation - 1, 0);
			else if (difficulty != Difficulty.PEACEFUL) food = Math.max(food - 1, 0);
		}
		boolean hurt = health > 0 && health < maxHealth;
		if (saturation > 0 && hurt && food >= 20) {
			if (++timer < 10) return Change.NONE;
			float spent = Math.min(saturation, 6);
			exhaust(spent);
			timer = 0;
			return new Change(spent / 6, 0);
		}
		if (food >= 18 && hurt) {
			if (++timer < 80) return Change.NONE;
			exhaust(6);
			timer = 0;
			return new Change(1, 0);
		}
		if (food <= 0) {
			if (++timer < 80) return Change.NONE;
			timer = 0;
			boolean starves = health > 10 || difficulty == Difficulty.HARD || health > 1 && difficulty == Difficulty.NORMAL;
			return starves ? new Change(0, 1) : Change.NONE;
		}
		timer = 0;
		return Change.NONE;
	}
}
