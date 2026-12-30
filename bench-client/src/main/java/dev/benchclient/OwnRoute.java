package dev.benchclient;

import com.google.gson.JsonObject;
import dev.benchclient.sim.path.Body;
import dev.benchclient.sim.path.PathFollower;
import dev.benchclient.sim.path.Spot;
import dev.benchclient.sim.path.Terrain;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Los caminos propios (`sim/path`) detrás de `Game.Route`: el mismo adaptador en el juego y en el simulador, porque
 * todo lo lee de `Game`. Mueve al jugador con las teclas, dentro de `follow`.
 *
 * Las puertas se abren y no se cierran, igual que hace Baritone: la del cuarto seguro la sigue cerrando `SafetyTask`
 * al esperar dentro.
 */
class OwnRoute implements Game.Route, Terrain, Body {
	private final Game game;
	private final PathFollower follower;
	/** Un estado se interpreta una vez. */
	private final Map<BlockState, Integer> codes = new IdentityHashMap<>();
	private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
	/** Sumadas en todos los cálculos del destino en curso. */
	private int expanded;

	OwnRoute(Game game) {
		this.game = game;
		follower = new PathFollower(this, this, this::note);
	}

	@Override
	public void go(BlockPos goal, Integer maxFall) {
		expanded = 0;
		follower.go(new Spot(goal.getX(), goal.getY(), goal.getZ()), maxFall);
	}

	@Override
	public void follow() {
		follower.follow();
	}

	@Override
	public boolean active() {
		return follower.active();
	}

	@Override
	public boolean idle() {
		return follower.idle();
	}

	@Override
	public void cancel() {
		follower.cancel();
		// Baritone suelta el mando al cancelar; aquí las teclas quedarían pulsadas.
		if (game.player() != null) Walker.stop(game);
	}

	@Override
	public boolean pathing() {
		return follower.pathing();
	}

	@Override
	public Object path() {
		return follower.path();
	}

	@Override
	public List<BlockPos> positions(Object path) {
		return follower.positions(path).stream().map(spot -> new BlockPos(spot.x(), spot.y(), spot.z())).toList();
	}

	@Override
	public String name() {
		return "propia";
	}

	@Override
	public void describe(JsonObject line) {
		if (follower.failure() != null) line.addProperty("motivo", follower.failure().name());
		line.addProperty("abiertas", expanded);
	}

	private void note(PathFollower.Computation computation) {
		var found = computation.route();
		expanded += found.expanded();
		if (!Recording.on()) return;
		Recording.nav("calculo", line -> {
			line.addProperty("motivo", computation.reason());
			line.addProperty("abiertas", found.expanded());
			line.addProperty("casillas", found.spots().size());
			line.addProperty("sinCargar", found.unloaded());
			line.addProperty("parcial", found.partial());
			if (found.failure() != null) line.addProperty("fallo", found.failure().name());
		});
	}

	@Override
	public int at(int x, int y, int z) {
		cursor.set(x, y, z);
		Game.World level = game.level();
		// Un chunk sin cargar se lee como aire.
		if (!level.hasChunkAt(cursor)) return UNLOADED;
		BlockState state = level.getBlockState(cursor);
		Integer code = codes.get(state);
		if (code == null) {
			code = code(state, level.blocks(), cursor);
			codes.put(state, code);
		}
		return code;
	}

	static int code(BlockState state, BlockGetter blocks, BlockPos pos) {
		if (!state.getFluidState().isEmpty()) return LIQUID;
		// Sin colisión o con ella entera, pero dañan o frenan.
		if (state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.COBWEB) || state.is(Blocks.SWEET_BERRY_BUSH)
			|| state.is(Blocks.POWDER_SNOW) || state.is(Blocks.MAGMA_BLOCK)) return OBSTACLE;
		VoxelShape shape = state.getCollisionShape(blocks, pos);
		if (state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand()) {
			AABB leaf = shape.bounds();
			int side = leaf.minX > 0.5 ? EAST : leaf.maxX < 0.5 ? WEST : leaf.minZ > 0.5 ? SOUTH : NORTH;
			return Terrain.door(side, state.getValue(DoorBlock.OPEN));
		}
		if (shape.isEmpty()) return AIR;
		return state.isCollisionShapeFullBlock(blocks, pos) ? SOLID : OBSTACLE;
	}

	@Override
	public double x() {
		return game.player().getX();
	}

	@Override
	public double y() {
		return game.player().getY();
	}

	@Override
	public double z() {
		return game.player().getZ();
	}

	@Override
	public double vx() {
		return game.player().getDeltaMovement().x;
	}

	@Override
	public double vz() {
		return game.player().getDeltaMovement().z;
	}

	@Override
	public boolean onGround() {
		return game.player().onGround();
	}

	@Override
	public float yaw() {
		return game.player().getYRot();
	}

	@Override
	public void drive(dev.benchclient.sim.Keys keys, float yaw) {
		game.player().setYRot(yaw);
		Game.Keys options = game.options();
		options.keyUp().setDown(keys.forward());
		options.keyDown().setDown(keys.back());
		options.keyLeft().setDown(keys.left());
		options.keyRight().setDown(keys.right());
		options.keyJump().setDown(keys.jump());
		options.keySprint().setDown(keys.sprint());
	}

	@Override
	public void openDoor(Spot door) {
		BlockPos pos = new BlockPos(door.x(), door.y(), door.z());
		BlockHitResult hit = Miner.aim(game.player(), pos);
		if (hit == null) hit = leaf(pos);
		// Sin verla desde aquí se reintenta tras la espera.
		if (hit == null) return;
		Miner.look(game.player(), hit.getLocation());
		game.gameMode().useItemOn(game.player(), InteractionHand.MAIN_HAND, hit);
	}

	/**
	 * Hacia el centro de la hoja. Con los ojos dentro de la casilla (se cerró con el worker en el hueco) no hay cara de
	 * la casilla a la que apuntar, pero la hoja sí se ve: sin esto se quedaba empujando la puerta para siempre.
	 */
	private BlockHitResult leaf(BlockPos pos) {
		VoxelShape shape = game.level().getBlockState(pos).getShape(game.level().blocks(), pos);
		if (shape.isEmpty()) return null;
		Vec3 eye = game.player().getEyePosition();
		Vec3 towards = shape.bounds().getCenter().add(pos.getX(), pos.getY(), pos.getZ()).subtract(eye);
		BlockHitResult hit = game.player().clip(eye, eye.add(towards.normalize().scale(game.player().blockInteractionRange())),
			ClipContext.Block.OUTLINE);
		return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos) ? hit : null;
	}

	@Override
	public List<double[]> others() {
		return game.level().players().stream().filter(other -> !other.isSpectator())
			.map(other -> new double[] {other.position().x, other.position().y, other.position().z}).toList();
	}
}
