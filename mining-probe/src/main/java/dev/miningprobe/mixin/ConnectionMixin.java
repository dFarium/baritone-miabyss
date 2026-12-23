package dev.miningprobe.mixin;

import dev.miningprobe.PacketTap;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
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

	@Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
	private void miningProbe$inbound(ChannelHandlerContext context, Packet<?> packet, CallbackInfo ci) {
		if (receiving == PacketFlow.CLIENTBOUND) PacketTap.inbound(packet);
	}

	@Inject(method = "sendPacket", at = @At("HEAD"))
	private void miningProbe$outbound(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
		if (receiving == PacketFlow.CLIENTBOUND) PacketTap.outbound(packet);
	}
}
