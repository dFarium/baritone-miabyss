package dev.benchclient;

import dev.benchclient.core.Ores;
import dev.benchclient.core.PickChoice;
import dev.benchclient.core.Trace;
import dev.benchclient.mixin.GameModeAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Gira y rompe en el mismo tick, con el alcance y la línea de visión del juego. Nunca más de un bloque por tick. */
final class Miner {
	private static final double[][] OFFSETS = {{0, 0}, {0.35, 0.35}, {-0.35, 0.35}, {0.35, -0.35}, {-0.35, -0.35}};

	private final Area area;
	/** Bloque a medias, o null. */
	private BlockPos current;
	/** La única casilla de fuera del área que se puede romper ahora, o null. */
	private BlockPos permitted;
	/** Falta `stone`: la roca se saca con Toque de seda. */
	private BooleanSupplier wantStone = () -> false;

	Miner(Area area) {
		this.area = area;
	}

	void wantsStone(BooleanSupplier wanted) {
		wantStone = wanted;
	}

	boolean busy() {
		return current != null;
	}

	/** Permiso para el próximo bloque, que puede estar fuera del área: mineral de la pared. */
	void permit(BlockPos pos) {
		permitted = pos.immutable();
	}

	/** Punto visible del bloque, comprobado con el mismo rayo que usa el juego para apuntar; null si no se puede. */
	static BlockHitResult aim(LocalPlayer player, BlockPos pos) {
		return aimFrom(player, player.getEyePosition(), pos, null);
	}

	/** Como el anterior, desde donde estarían los ojos y solo por la cara pedida (null: cualquiera). */
	static BlockHitResult aimFrom(LocalPlayer player, Vec3 eye, BlockPos pos, Direction only) {
		return aimFrom(player, eye, pos, only, () -> true);
	}

	/** Como el anterior, pidiendo permiso para cada rayo: la traza no puede gastar sin tope. */
	static BlockHitResult aimFrom(LocalPlayer player, Vec3 eye, BlockPos pos, Direction only, BooleanSupplier ray) {
		double range = player.blockInteractionRange();
		for (Direction face : Direction.values()) {
			if (only != null && face != only) continue;
			Vec3 normal = face.getUnitVec3();
			Vec3 center = Vec3.atCenterOf(pos).relative(face, 0.5);
			if (eye.subtract(center).dot(normal) <= 0) continue;
			for (double[] offset : OFFSETS) {
				Vec3 point = switch (face.getAxis()) {
					case X -> center.add(0, offset[0], offset[1]);
					case Y -> center.add(offset[0], 0, offset[1]);
					case Z -> center.add(offset[0], offset[1], 0);
				};
				if (eye.distanceToSqr(point) > range * range) continue;
				if (!ray.getAsBoolean()) return null;
				Vec3 end = eye.add(point.subtract(eye).normalize().scale(range));
				BlockHitResult hit = player.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
				if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos) && (only == null || hit.getDirection() == only)) return hit;
			}
		}
		return null;
	}

	/** Empieza un bloque. Devuelve true si se rompió en este mismo tick. */
	boolean start(Minecraft mc, BlockHitResult hit) {
		BlockPos pos = hit.getBlockPos();
		if (!area.contains(pos) && !pos.equals(permitted)) throw new IllegalStateException("Fuera del área: " + pos);
		permitted = null;
		BlockState state = mc.level.getBlockState(pos);
		// Con un bloque a medias no se cambia de casilla. Sin pico servible no se rompe: ni a mano ni con el gastado.
		if (current == null && !hold(mc, state)) return false;
		look(mc.player, hit.getLocation());
		trace(pos, state);
		mc.gameMode.startDestroyBlock(pos, hit.getDirection());
		if (state.getDestroyProgress(mc.player, mc.level, pos) >= 1) {
			swing(mc.player);
			return true;
		}
		current = pos.immutable();
		// El juego también suma el primer avance en el mismo tick del clic.
		return advance(mc, hit);
	}

	/** No queda pico con el que picar: la excavación espera. Leerlo es local, sin paquetes. */
	static boolean exhausted(LocalPlayer player) {
		return !PickChoice.usable(picks(player.getInventory()));
	}

	/** Deja en la mano el pico que toca para este bloque; si ya está, no manda nada. False sin ninguno servible. */
	private boolean hold(Minecraft mc, BlockState state) {
		Inventory inventory = mc.player.getInventory();
		int slot = PickChoice.choose(picks(inventory), inventory.getSelectedSlot(), Ores.ore(state.typeHolder().getRegisteredName()),
			wantStone.getAsBoolean());
		if (slot < 0) return false;
		inventory.setSelectedSlot(slot);
		// `startDestroyBlock` no manda la casilla: sin esto el servidor recibiría la rotura con el pico anterior.
		access(mc).bench$sendCarriedItem();
		return true;
	}

	/** Los picos de la barra. */
	static List<PickChoice.Pick> picks(Inventory inventory) {
		List<PickChoice.Pick> picks = new ArrayList<>();
		for (int slot = 0; slot < 9; slot++) add(picks, slot, inventory.getItem(slot));
		return picks;
	}

	/** Añade el montón si es un pico. */
	static void add(List<PickChoice.Pick> picks, int slot, ItemStack item) {
		if (!item.is(ItemTags.PICKAXES)) return;
		boolean silk = false;
		int fortune = 0;
		for (var enchantment : item.getEnchantments().entrySet()) {
			if (enchantment.getKey().is(Enchantments.SILK_TOUCH)) silk = true;
			if (enchantment.getKey().is(Enchantments.FORTUNE)) fortune = enchantment.getIntValue();
		}
		// Un irrompible no cuenta como dañable.
		double durability = item.isDamageableItem() ? 100.0 * (item.getMaxDamage() - item.getDamageValue()) / item.getMaxDamage() : 100;
		picks.add(new PickChoice.Pick(slot, silk, fortune, durability));
	}

	/** Sigue con el bloque a medias. Devuelve true si se rompió. */
	boolean resume(Minecraft mc) {
		BlockHitResult hit = mc.level.getBlockState(current).isAir() ? null : aim(mc.player, current);
		access(mc).bench$setDestroying(true);
		if (hit == null) {
			// Desapareció o quedó tapado: se cancela también en el servidor.
			mc.gameMode.stopDestroyBlock();
			current = null;
			return false;
		}
		look(mc.player, hit.getLocation());
		if (Trace.on()) trace(current, mc.level.getBlockState(current));
		return advance(mc, hit);
	}

	/** Antes de golpear: roto el bloque ya no se sabe qué era. */
	private static void trace(BlockPos pos, BlockState state) {
		if (Trace.on()) Trace.strike(pos.getX(), pos.getY(), pos.getZ(), Ores.ore(state.typeHolder().getRegisteredName()));
	}

	private boolean advance(Minecraft mc, BlockHitResult hit) {
		mc.gameMode.continueDestroyBlock(current, hit.getDirection());
		swing(mc.player);
		boolean broken = mc.level.getBlockState(current).isAir();
		if (broken) {
			current = null;
			access(mc).bench$setDestroyDelay(0);
		}
		// Sin el botón del ratón pulsado, el juego cancelaría el bloque a medias en este mismo tick.
		access(mc).bench$setDestroying(false);
		return broken;
	}

	void stop(Minecraft mc) {
		if (current != null) access(mc).bench$setDestroying(true);
		mc.gameMode.stopDestroyBlock();
		current = null;
	}

	private static GameModeAccess access(Minecraft mc) {
		return (GameModeAccess) mc.gameMode;
	}

	private static void swing(LocalPlayer player) {
		player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
	}

	static void look(LocalPlayer player, Vec3 point) {
		Vec3 d = point.subtract(player.getEyePosition());
		player.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
		player.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
	}
}
