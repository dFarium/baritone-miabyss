package dev.miningprobe;

import dev.miningprobe.mixin.InteractAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.BlockHitResult;

/** Nombres propios de 1.21.11. Cada versión tiene su `Compat` con las mismas firmas. */
final class Compat {
	private Compat() {}

	static void showLocalMessage(LocalPlayer player, Component text) {
		player.displayClientMessage(text, false);
	}

	static boolean screenOpen(Minecraft mc) {
		return mc.screen != null;
	}

	static long filledSlots(ItemContainerContents contents) {
		return contents.nonEmptyStream().count();
	}

	static InteractionHand hand(ServerboundUseItemPacket packet) {
		return packet.getHand();
	}

	static int sequence(ServerboundUseItemPacket packet) {
		return packet.getSequence();
	}

	static InteractionHand hand(ServerboundUseItemOnPacket packet) {
		return packet.getHand();
	}

	static int sequence(ServerboundUseItemOnPacket packet) {
		return packet.getSequence();
	}

	static BlockHitResult hit(ServerboundUseItemOnPacket packet) {
		return packet.getHitResult();
	}

	static String clickMode(ServerboundContainerClickPacket packet) {
		return packet.clickType().name();
	}

	/** Entidad golpeada o usada, o null si el paquete es de otra cosa. */
	static Integer interactedEntity(Packet<?> packet) {
		return packet instanceof ServerboundInteractPacket ? ((InteractAccess) packet).miningProbe$entityId() : null;
	}
}
