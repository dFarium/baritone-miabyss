package dev.miningprobe.selftest;

import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

/** Rompe bloques al alcance durante unos segundos y cierra el juego. Solo contra 127.0.0.1. */
public final class SelfTest implements ClientModInitializer {
	private static final int MINING_TICKS = 300;
	/** La Eficiencia llega como atributo desde el servidor, un viaje de red después de tomar el pico. */
	private static final int WARMUP_TICKS = 20;

	private int warmup;
	private int ticks;

	@Override
	public void onInitializeClient() {
		Thread thread = new Thread(() -> {
			try {
				while (ticks < MINING_TICKS + 40) {
					Thread.sleep(50);
					Minecraft.getInstance().submit(this::tick).join();
				}
				Minecraft.getInstance().execute(Minecraft.getInstance()::stop);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		}, "mining-probe-selftest");
		thread.setDaemon(true);
		thread.start();
	}

	private void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.getCurrentServer() == null) return;
		if (!mc.getCurrentServer().ip.startsWith("127.0.0.1")) throw new IllegalStateException("Solo localhost");
		// Empieza cuando el servidor de pruebas entrega el pico.
		if (mc.player.getMainHandItem() == ItemStack.EMPTY || mc.player.getMainHandItem().isEmpty()) return;
		if (warmup++ < WARMUP_TICKS) return;
		if (ticks == MINING_TICKS - 20) {
			for (var entity : mc.level.entitiesForRendering()) {
				if (BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath().equals("cow")) mc.gameMode.attack(mc.player, entity);
			}
		}
		if (ticks++ >= MINING_TICKS) return;
		BlockPos feet = mc.player.blockPosition();
		for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-3, -1, -3), feet.offset(3, -1, 3))) {
			boolean support = Math.abs(pos.getX() - feet.getX()) <= 1 && Math.abs(pos.getZ() - feet.getZ()) <= 1;
			if (support || mc.level.getBlockState(pos).isAir()) continue;
			mc.gameMode.startDestroyBlock(pos.immutable(), Direction.UP);
			return;
		}
	}
}
