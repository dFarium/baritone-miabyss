package dev.benchclient.mixin;

import dev.benchclient.BenchClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Solo lee. Al final del método ya se está en el hilo del juego. */
@Mixin(ClientPacketListener.class)
abstract class PacketListenerMixin {
	/** Al final: antes, la primera llamada llega desde el hilo de red. */
	@Inject(method = "handleBlockChangedAck", at = @At("TAIL"))
	private void bench$ack(net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket packet, CallbackInfo info) {
		dev.benchclient.Recording.ack(packet.sequence());
	}

	@Inject(method = "handleTakeItemEntity", at = @At("TAIL"))
	private void bench$take(net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket packet, CallbackInfo info) {
		dev.benchclient.Recording.took(packet.getItemId(), packet.getPlayerId());
	}

	@Inject(method = "handleLevelChunkWithLight", at = @At("TAIL"))
	private void bench$chunk(net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket packet, CallbackInfo info) {
		dev.benchclient.Recording.chunk(packet.x(), packet.z());
	}

	@Inject(method = "handleLogin", at = @At("TAIL"))
	private void bench$login(ClientboundLoginPacket packet, CallbackInfo ci) {
		if (BenchClient.standalone() != null) BenchClient.standalone().login((ClientPacketListener) (Object) this, packet.commonPlayerSpawnInfo());
	}

	@Inject(method = "handleDamageEvent", at = @At("TAIL"))
	private void bench$damage(ClientboundDamageEventPacket packet, CallbackInfo ci) {
		var player = Minecraft.getInstance().player;
		// Sin entidad causante (caída, lava, hambre) no es un mob.
		if (player != null && packet.entityId() == player.getId() && packet.sourceCauseId() >= 0) BenchClient.hurtBy = packet.sourceCauseId();
	}

	@Inject(method = "handlePlayerCombatKill", at = @At("TAIL"))
	private void bench$death(ClientboundPlayerCombatKillPacket packet, CallbackInfo ci) {
		var player = Minecraft.getInstance().player;
		if (player != null && packet.playerId() == player.getId()) BenchClient.died = packet.message().getString();
	}
}
