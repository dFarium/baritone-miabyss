package dev.benchclient.mixin;

import dev.benchclient.BenchClient;
import dev.benchclient.Recording;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class ConnectionMixin {
	@Shadow @Final private PacketFlow receiving;

	@Inject(method = "sendPacket", at = @At("HEAD"))
	private void bench$count(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
		if (receiving != PacketFlow.CLIENTBOUND) return;
		BenchClient.SENT.incrementAndGet();
		Recording.sent(packet);
	}
}
