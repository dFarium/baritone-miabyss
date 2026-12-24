package dev.miningprobe;

import com.google.gson.JsonObject;
import java.util.concurrent.atomic.AtomicInteger;
import dev.miningprobe.mixin.GameModeAccess;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Muestra el estado del jugador una vez por tick de cliente. */
public final class Sampler {
	/** Se sigue muestreando un poco después de minar, para ver el final de cada secuencia. */
	private static final int ACTIVE_TICKS = 100;

	/** Paquetes que el juego envió desde el tick anterior. Solo se cuentan. */
	static final AtomicInteger SENT = new AtomicInteger();
	static volatile int ownId = Integer.MIN_VALUE;
	private static volatile Vec3 position;
	private static volatile long lastBreakTick = Long.MIN_VALUE / 2;
	private static LocalPlayer announced;

	private Sampler() {}

	static boolean isNear(Vec3 point, double radius) {
		Vec3 own = position;
		return own != null && own.distanceToSqr(point) <= radius * radius;
	}

	public static void endTick(Minecraft mc) {
		ProbeLog.clientTick++;
		int sent = SENT.getAndSet(0);
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null) {
			position = null;
			return;
		}
		position = player.getEyePosition();
		ProbeLog.guard(() -> {
			if (announced == null) session(mc);
			if (announced != player) {
				announced = player;
				EntityScout.reset();
				Compat.showLocalMessage(player, Component.literal("[mining-probe] registrando en esta PC"));
			}
			EntityScout.tick(mc.level, player);
			if (ProbeLog.clientTick - lastBreakTick <= ACTIVE_TICKS || mc.options.keyAttack.isDown()) tick(mc, player, sent);
		});
	}

	private static void session(Minecraft mc) {
		JsonObject e = ProbeLog.event("session");
		e.addProperty("schema", ProbeLog.SCHEMA);
		e.addProperty("wallMillis", System.currentTimeMillis());
		e.addProperty("minecraft", SharedConstants.getCurrentVersion().name());
		e.addProperty("server", mc.getCurrentServer() == null ? "local" : mc.getCurrentServer().ip);
		JsonObject mods = new JsonObject();
		FabricLoader.getInstance().getAllMods().stream()
			.filter(m -> m.getContainingMod().isEmpty())
			.forEach(m -> mods.addProperty(m.getMetadata().getId(), m.getMetadata().getVersion().getFriendlyString()));
		e.add("mods", mods);
		ProbeLog.write(e);
	}

	private static void tick(Minecraft mc, LocalPlayer player, int sent) {
		JsonObject e = ProbeLog.event("tick");
		e.add("pos", Describe.vec(player.position()));
		e.addProperty("onGround", player.onGround());
		e.add("rot", Describe.array(Describe.round(player.getYRot()), Describe.round(player.getXRot())));
		e.addProperty("attack", mc.options.keyAttack.isDown());
		e.addProperty("screen", Compat.screenOpen(mc));
		e.addProperty("fps", mc.getFps());
		e.addProperty("sent", sent);
		haste(e, player);
		if (mc.gameMode != null) {
			GameModeAccess mode = (GameModeAccess) mc.gameMode;
			e.addProperty("breaking", mc.gameMode.isDestroying());
			e.addProperty("progress", mode.miningProbe$destroyProgress());
			e.addProperty("delay", mode.miningProbe$destroyDelay());
		}
		if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
			e.add("target", Describe.pos(hit.getBlockPos()));
			e.addProperty("targetState", Describe.state(player.level().getBlockState(hit.getBlockPos())));
		}
		ProbeLog.write(e);
	}

	private static void haste(JsonObject e, LocalPlayer player) {
		var haste = player.getEffect(MobEffects.HASTE);
		e.addProperty("haste", haste == null ? 0 : haste.getAmplifier() + 1);
		e.addProperty("hasteTicks", haste == null ? 0 : haste.getDuration());
	}

	/** `progress` >= 1 significa que, según el cliente, el bloque se rompe al instante. */
	static void describeBreak(JsonObject e, BlockPos pos) {
		lastBreakTick = ProbeLog.clientTick;
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) return;
		BlockState state = BlockTap.stateBeforeBreak(pos, player.level().getBlockState(pos));
		e.addProperty("state", Describe.state(state));
		e.addProperty("progressPerTick", Describe.round(state.getDestroyProgress(player, player.level(), pos)));
		e.addProperty("onGround", player.onGround());
		haste(e, player);
		describeHeld(e);
	}

	static void describeHeld(JsonObject e) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) return;
		e.addProperty("hotbar", player.getInventory().getSelectedSlot());
		e.add("held", Describe.item(player.getMainHandItem()));
	}
}
