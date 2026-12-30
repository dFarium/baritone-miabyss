package dev.benchclient;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;

/**
 * **Todo lo falso del armazón, junto.** Envuelve a `SimGame` y contesta lo que aún no tiene. Cada cosa se cuenta y sale
 * en el resultado como `sustituto: X`; al conectar la de verdad, se borra de aquí:
 *
 * <ul>
 * <li>ruta: línea recta a velocidad fija, atravesando bloques (la de verdad: `SimRoute`)
 * <li>inventario: al llenarse se vacía en el acto (depósito, mochilas y lava)
 * <li>amenazas: ninguna
 * <li>servidor: la dirección es "sim"
 * </ul>
 */
final class Substitutes implements Game {
	private final SimGame game;
	private final double step;
	private final int emptyAt;
	private final Route route = new Straight();
	private final World world = new View();
	private BlockPos goal;
	int trips, routedTicks, emptied, emptiedStacks;

	/** `emptyAt`: con estas casillas libres o menos se vacía. */
	Substitutes(SimGame game, double blocksPerSecond, int emptyAt) {
		this.game = game;
		this.step = blocksPerSecond / 20;
		this.emptyAt = emptyAt;
	}

	/** Un tick de ruta, antes de que el jugador se mueva. True si la ruta lo movió. */
	boolean walk() {
		if (goal == null) return false;
		var player = game.engine();
		double dx = goal.getX() + 0.5 - player.x, dy = goal.getY() - player.y, dz = goal.getZ() + 0.5 - player.z;
		double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
		double part = distance <= step ? 1 : step / distance;
		player.x += dx * part;
		player.y += dy * part;
		player.z += dz * part;
		player.vx = player.vy = player.vz = 0;
		player.onGround = part == 1;
		if (part == 1) goal = null;
		routedTicks++;
		return true;
	}

	/** Vacía el inventario si está casi lleno: se quedan las herramientas y un montón de piedra para parchar. */
	void empty() {
		var slots = game.inventory().getNonEquipmentItems();
		long free = slots.stream().filter(ItemStack::isEmpty).count();
		if (free > emptyAt) return;
		boolean keptStone = false;
		for (int i = 0; i < slots.size(); i++) {
			ItemStack stack = slots.get(i);
			if (stack.isEmpty() || stack.getMaxStackSize() == 1) continue;
			if (!keptStone && stack.typeHolder().getRegisteredName().endsWith("stone")) {
				keptStone = true;
				continue;
			}
			game.inventory().setItem(i, ItemStack.EMPTY);
			emptiedStacks++;
		}
		emptied++;
	}

	@Override
	public Body player() {
		return game.player();
	}

	@Override
	public World level() {
		return world;
	}

	@Override
	public Hands gameMode() {
		return game.gameMode();
	}

	@Override
	public Keys options() {
		return game.options();
	}

	@Override
	public Route route() {
		return route;
	}

	@Override
	public long nanoTime() {
		return game.nanoTime();
	}

	@Override
	public long millis() {
		return game.millis();
	}

	@Override
	public dev.benchclient.core.Params params() {
		return game.params();
	}

	@Override
	public String serverAddress() {
		return "sim";
	}

	@Override
	public void closeDeathScreen() {
	}

	@Override
	public int takeHurtBy() {
		return game.takeHurtBy();
	}

	@Override
	public String died() {
		return game.died();
	}

	@Override
	public void forgetDeath() {
		game.forgetDeath();
	}

	@Override
	public void holdingUse(boolean holding) {
		game.holdingUse(holding);
	}

	@Override
	public boolean placeRecipe(String block, int ingredients) {
		return game.placeRecipe(block, ingredients);
	}

	private final class View implements World {
		@Override
		public BlockState getBlockState(BlockPos pos) {
			return game.level().getBlockState(pos);
		}

		@Override
		public FluidState getFluidState(BlockPos pos) {
			return game.level().getFluidState(pos);
		}

		@Override
		public boolean hasChunkAt(BlockPos pos) {
			return game.level().hasChunkAt(pos);
		}

		@Override
		public BlockGetter blocks() {
			return game.level().blocks();
		}

		@Override
		public List<Drop> drops(AABB zone) {
			return game.level().drops(zone);
		}

		@Override
		public Drop drop(int id) {
			return game.level().drop(id);
		}

		@Override
		public boolean hasEntity(int id) {
			return game.level().hasEntity(id);
		}

		@Override
		public boolean isPlayer(int id) {
			return game.level().isPlayer(id);
		}

		@Override
		public List<Other> players() {
			return game.level().players();
		}

		@Override
		public List<Seen> threats() {
			return List.of();
		}

		@Override
		public boolean noBlockCollision(AABB box) {
			return game.level().noBlockCollision(box);
		}
	}

	private final class Straight implements Route {
		@Override
		public void go(BlockPos target, Integer maxFall) {
			goal = target.immutable();
			trips++;
		}

		@Override
		public void follow() {
		}

		@Override
		public boolean active() {
			return goal != null;
		}

		@Override
		public boolean idle() {
			return goal == null;
		}

		@Override
		public void cancel() {
			goal = null;
		}

		@Override
		public boolean pathing() {
			return goal != null;
		}

		@Override
		public Object path() {
			return null;
		}

		@Override
		public List<BlockPos> positions(Object path) {
			return List.of();
		}
	}
}
