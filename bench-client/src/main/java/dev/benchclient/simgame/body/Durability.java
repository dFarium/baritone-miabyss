package dev.benchclient.simgame.body;

import java.util.SplittableRandom;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;

/** El desgaste del pico: un punto por bloque con dureza, y con Irrompibilidad n solo con probabilidad 1/(n+1). */
public final class Durability {
	private final SplittableRandom random;

	public Durability(long seed) {
		random = new SplittableRandom(seed);
	}

	/** Puntos de daño de una rotura, sin tocar ningún objeto. */
	public int damage(int unbreaking, float hardness) {
		if (hardness == 0) return 0;
		return unbreaking > 0 && random.nextInt(unbreaking + 1) != 0 ? 0 : 1;
	}

	/**
	 * Aplica la rotura al pico; lo vacía si se rompe. Sin durabilidad o con `unbreakable` (los del banco) no cambia.
	 * Devuelve true si se rompió.
	 */
	public boolean mined(ItemStack pick, int unbreaking, float hardness) {
		if (!pick.isDamageableItem()) return false;
		int damage = damage(unbreaking, hardness);
		if (damage == 0) return false;
		pick.set(DataComponents.DAMAGE, pick.getDamageValue() + damage);
		if (pick.getDamageValue() < pick.getMaxDamage()) return false;
		pick.shrink(1);
		return true;
	}
}
