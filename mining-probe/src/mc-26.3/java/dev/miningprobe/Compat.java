package dev.miningprobe;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.BlockHitResult;

/** Nombres propios de 26.3. Cada versión tiene su `Compat` con las mismas firmas. */
final class Compat {
	private Compat() {}

	static void showLocalMessage(LocalPlayer player, Component text) {
		player.sendSystemMessage(text);
	}

	static boolean screenOpen(Minecraft mc) {
		return mc.gui.screen() != null;
	}

	static long filledSlots(ItemContainerContents contents) {
		return contents.nonEmptyItemCopyStream().count();
	}

	static InteractionHand hand(ServerboundUseItemPacket packet) {
		return packet.hand();
	}

	static int sequence(ServerboundUseItemPacket packet) {
		return packet.sequence();
	}

	static InteractionHand hand(ServerboundUseItemOnPacket packet) {
		return packet.hand();
	}

	static int sequence(ServerboundUseItemOnPacket packet) {
		return packet.sequence();
	}

	static BlockHitResult hit(ServerboundUseItemOnPacket packet) {
		return packet.hitResult();
	}

	static String clickMode(ServerboundContainerClickPacket packet) {
		return packet.containerInput().name();
	}

	/** Entidad golpeada o usada, o null si el paquete es de otra cosa. */
	static Integer interactedEntity(Packet<?> packet) {
		return switch (packet) {
			case ServerboundAttackPacket attack -> attack.entityId();
			case ServerboundInteractPacket interact -> interact.entityId();
			default -> null;
		};
	}
}
