package dev.benchclient;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Techo real de cliente, red y servidor: desde un punto fijo rompe un bloque por tick, siempre a la vista y al alcance.
 * Cuando no queda ninguno pide que lo muevan; esos ticks se cuentan aparte porque no miden minado.
 */
final class BurstController implements Controller {
	/** Separación entre puntos: menor que el diámetro del alcance, para que casi no queden restos entre ellos. */
	private static final int SPACING = 7;
	private static final int MARGIN = 3;
	private static final int SETTLED_TICKS = 3;

	private final Area area;
	private final Control control;
	private final List<BlockPos> stands = new ArrayList<>();
	private int stand;
	private boolean moving;
	private int settled;

	BurstController(Area area, Control control) {
		this.area = area;
		this.control = control;
		for (int x = area.minX() + MARGIN; x <= area.maxX(); x += SPACING) {
			for (int z = area.minZ() + MARGIN; z <= area.maxZ(); z += SPACING) stands.add(new BlockPos(x, area.maxY() + 1, z));
		}
	}

	@Override
	public void start(Minecraft mc) {}

	@Override
	public void tick(Minecraft mc) {
		LocalPlayer player = mc.player;
		if (moving) {
			boolean arrived = player.onGround() && player.position().distanceToSqr(Vec3.atBottomCenterOf(stands.get(stand))) < 0.01;
			settled = arrived ? settled + 1 : 0;
			if (settled < SETTLED_TICKS) return;
			moving = false;
		}
		BlockHitResult target = findTarget(player);
		if (target == null) {
			if (stand + 1 >= stands.size()) throw new IllegalStateException("Se acabó el terreno antes que la ventana");
			moving = true;
			settled = 0;
			BlockPos next = stands.get(++stand);
			JsonObject move = Control.message("move");
			move.addProperty("x", next.getX() + 0.5);
			move.addProperty("y", next.getY());
			move.addProperty("z", next.getZ() + 0.5);
			control.send(move);
			return;
		}
		look(player, target.getLocation());
		mc.gameMode.startDestroyBlock(target.getBlockPos(), target.getDirection());
		player.swing(InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
	}

	/** Primero los más altos: así los de abajo quedan a la vista. */
	private BlockHitResult findTarget(LocalPlayer player) {
		Vec3 eye = player.getEyePosition();
		int reach = Mth.ceil(player.blockInteractionRange());
		BlockPos center = BlockPos.containing(eye);
		List<BlockPos> candidates = new ArrayList<>();
		for (BlockPos pos : BlockPos.betweenClosed(center.offset(-reach, -reach - 1, -reach), center.offset(reach, 0, reach))) {
			if (area.contains(pos) && !isSupport(pos) && !player.level().getBlockState(pos).isAir()) candidates.add(pos.immutable());
		}
		candidates.sort(Comparator.<BlockPos>comparingInt(pos -> -pos.getY())
			.thenComparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(eye)));
		for (BlockPos pos : candidates) {
			BlockHitResult hit = visibleFace(player, eye, pos);
			if (hit != null) return hit;
		}
		return null;
	}

	/** Lanza el mismo rayo que usa el juego para apuntar; null si algo tapa el bloque o está demasiado lejos. */
	private static BlockHitResult visibleFace(LocalPlayer player, Vec3 eye, BlockPos pos) {
		for (Direction face : Direction.values()) {
			Vec3 point = Vec3.atCenterOf(pos).relative(face, 0.5);
			if (eye.subtract(point).dot(face.getUnitVec3()) <= 0) continue;
			Vec3 direction = point.subtract(eye).normalize();
			BlockHitResult hit = player.level().clip(new ClipContext(eye, eye.add(direction.scale(player.blockInteractionRange())),
				ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
			if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos)) return hit;
		}
		return null;
	}

	/** Las columnas donde se parará el jugador no se tocan. */
	private boolean isSupport(BlockPos pos) {
		return (pos.getX() - area.minX() - MARGIN) % SPACING == 0 && (pos.getZ() - area.minZ() - MARGIN) % SPACING == 0;
	}

	private static void look(LocalPlayer player, Vec3 point) {
		Vec3 d = point.subtract(player.getEyePosition());
		player.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
		player.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
	}

	@Override
	public String activity(Minecraft mc) {
		return moving ? "traslada" : "apunta";
	}

	@Override
	public void stop(Minecraft mc) {
		mc.gameMode.stopDestroyBlock();
	}
}
