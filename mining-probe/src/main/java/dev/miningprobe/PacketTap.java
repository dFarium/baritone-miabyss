package dev.miningprobe;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.BrandPayload;
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks;
import net.minecraft.network.protocol.game.*;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Lee los paquetes que ya entran y salen. Nunca los crea, modifica ni cancela. */
public final class PacketTap {
	/** Los bloques lejanos no aportan nada; además evita registrar el mapa. */
	private static final double BLOCK_RADIUS = 16;
	private static final double SOUND_RADIUS = 32;

	private PacketTap() {}

	/** Se ejecuta en el hilo de red, justo al llegar el paquete: el instante no depende de los FPS. */
	public static void inbound(Packet<?> packet) {
		if (packet instanceof BundlePacket<?> bundle) {
			bundle.subPackets().forEach(PacketTap::inbound);
			return;
		}
		ProbeLog.guard(() -> handleInbound(packet));
	}

	private static void handleInbound(Packet<?> packet) {
		switch (packet) {
			case ClientboundBlockChangedAckPacket p -> {
				JsonObject e = ProbeLog.event("ack");
				e.addProperty("seq", p.sequence());
				ProbeLog.write(e);
			}
			case ClientboundBlockUpdatePacket p -> blockUpdate(p.getPos(), p.getBlockState());
			case ClientboundSectionBlocksUpdatePacket p -> p.runUpdates(PacketTap::blockUpdate);
			case ClientboundSetTimePacket p -> {
				JsonObject e = ProbeLog.event("serverTime");
				e.addProperty("gameTime", p.gameTime());
				ProbeLog.write(e);
			}
			case ClientboundSelectKnownPacks p -> {
				JsonObject e = ProbeLog.event("knownPacks");
				JsonArray packs = new JsonArray();
				p.knownPacks().forEach(k -> packs.add(k.namespace() + ":" + k.id() + "@" + k.version()));
				e.add("packs", packs);
				ProbeLog.write(e);
			}
			case ClientboundCustomPayloadPacket p -> {
				if (p.payload() instanceof BrandPayload brand) {
					JsonObject e = ProbeLog.event("brand");
					e.addProperty("brand", brand.brand());
					ProbeLog.write(e);
				}
			}
			case ClientboundLoginPacket p -> {
				Sampler.ownId = p.playerId();
				JsonObject e = ProbeLog.event("login");
				e.addProperty("viewDistance", p.chunkRadius());
				e.addProperty("simulationDistance", p.simulationDistance());
				spawnInfo(e, p.commonPlayerSpawnInfo());
				ProbeLog.write(e);
			}
			case ClientboundRespawnPacket p -> {
				JsonObject e = ProbeLog.event("respawn");
				spawnInfo(e, p.commonPlayerSpawnInfo());
				ProbeLog.write(e);
			}
			case ClientboundPlayerPositionPacket p -> {
				JsonObject e = ProbeLog.event("teleport");
				e.add("pos", Describe.vec(p.change().position()));
				e.addProperty("relative", p.relatives().toString());
				ProbeLog.write(e);
			}
			case ClientboundSetHealthPacket p -> {
				JsonObject e = ProbeLog.event("health");
				e.addProperty("health", p.getHealth());
				e.addProperty("food", p.getFood());
				e.addProperty("saturation", p.getSaturation());
				ProbeLog.write(e);
			}
			case ClientboundUpdateMobEffectPacket p when p.getEntityId() == Sampler.ownId -> {
				JsonObject e = ProbeLog.event("effect");
				e.addProperty("effect", Describe.key(p.getEffect()));
				e.addProperty("amplifier", p.getEffectAmplifier());
				e.addProperty("duration", p.getEffectDurationTicks());
				ProbeLog.write(e);
			}
			case ClientboundRemoveMobEffectPacket p when p.entityId() == Sampler.ownId -> {
				JsonObject e = ProbeLog.event("effectEnd");
				e.addProperty("effect", Describe.key(p.effect()));
				ProbeLog.write(e);
			}
			case ClientboundUpdateAttributesPacket p when p.getEntityId() == Sampler.ownId -> {
				JsonObject e = ProbeLog.event("attributes");
				JsonObject values = new JsonObject();
				for (var snapshot : p.getValues()) {
					JsonObject value = new JsonObject();
					value.addProperty("base", snapshot.base());
					JsonArray modifiers = new JsonArray();
					snapshot.modifiers().forEach(m -> modifiers.add(m.id() + " " + m.operation() + " " + m.amount()));
					if (!modifiers.isEmpty()) value.add("modifiers", modifiers);
					values.add(Describe.key(snapshot.attribute()), value);
				}
				e.add("values", values);
				ProbeLog.write(e);
			}
			case ClientboundDamageEventPacket p when p.entityId() == Sampler.ownId -> {
				JsonObject e = ProbeLog.event("damage");
				e.addProperty("source", Describe.key(p.sourceType()));
				e.addProperty("causeEntity", p.sourceCauseId());
				e.addProperty("directEntity", p.sourceDirectId());
				ProbeLog.write(e);
			}
			case ClientboundSoundPacket p ->
				sound(p.getSound().value(), p.getSource(), new Vec3(p.getX(), p.getY(), p.getZ()), null);
			case ClientboundSoundEntityPacket p -> sound(p.getSound().value(), p.getSource(), null, p.getId());
			case ClientboundOpenScreenPacket p -> {
				JsonObject e = ProbeLog.event("screenOpen");
				e.addProperty("container", p.getContainerId());
				e.addProperty("menu", String.valueOf(net.minecraft.core.registries.BuiltInRegistries.MENU.getKey(p.getType())));
				e.addProperty("title", Describe.text(p.getTitle()));
				ProbeLog.write(e);
			}
			case ClientboundContainerSetContentPacket p -> containerContent(p.containerId(), p.stateId(), p.items());
			case ClientboundContainerSetSlotPacket p -> {
				JsonObject e = ProbeLog.event("slot");
				e.addProperty("container", p.getContainerId());
				e.addProperty("state", p.getStateId());
				e.addProperty("slot", p.getSlot());
				e.add("item", Describe.item(p.getItem()));
				ProbeLog.write(e);
			}
			// Del chat solo interesa el aviso de veta; el resto no se registra.
			case ClientboundSystemChatPacket p -> {
				String text = p.content().getString();
				if (text.toLowerCase(Locale.ROOT).contains("hidden vein")) {
					JsonObject e = ProbeLog.event("oreFind");
					e.addProperty("text", Describe.limit(text));
					ProbeLog.write(e);
				}
			}
			default -> { }
		}
	}

	public static void outbound(Packet<?> packet) {
		Sampler.SENT.incrementAndGet();
		ProbeLog.guard(() -> handleOutbound(packet));
	}

	private static void handleOutbound(Packet<?> packet) {
		// Permite distinguir un mob que ataca de uno que responde a un golpe.
		Integer entity = Compat.interactedEntity(packet);
		if (entity != null) {
			JsonObject e = ProbeLog.event("interactEntity");
			e.addProperty("entity", entity);
			Sampler.describeHeld(e);
			ProbeLog.write(e);
			return;
		}
		switch (packet) {
			case ServerboundPlayerActionPacket p -> {
				JsonObject e = ProbeLog.event("action");
				e.addProperty("action", p.getAction().name());
				e.addProperty("seq", p.getSequence());
				e.add("pos", Describe.pos(p.getPos()));
				Sampler.describeBreak(e, p.getPos());
				ProbeLog.write(e);
			}
			case ServerboundUseItemPacket p -> {
				JsonObject e = ProbeLog.event("useItem");
				e.addProperty("hand", Compat.hand(p).name());
				e.addProperty("seq", Compat.sequence(p));
				Sampler.describeHeld(e);
				ProbeLog.write(e);
			}
			case ServerboundUseItemOnPacket p -> {
				JsonObject e = ProbeLog.event("useItemOn");
				e.addProperty("hand", Compat.hand(p).name());
				e.addProperty("seq", Compat.sequence(p));
				e.add("pos", Describe.pos(Compat.hit(p).getBlockPos()));
				Sampler.describeHeld(e);
				ProbeLog.write(e);
			}
			case ServerboundContainerClickPacket p -> {
				JsonObject e = ProbeLog.event("click");
				e.addProperty("container", p.containerId());
				e.addProperty("state", p.stateId());
				e.addProperty("slot", p.slotNum());
				e.addProperty("button", p.buttonNum());
				e.addProperty("mode", Compat.clickMode(p));
				ProbeLog.write(e);
			}
			case ServerboundContainerClosePacket p -> {
				JsonObject e = ProbeLog.event("screenClose");
				e.addProperty("container", p.getContainerId());
				ProbeLog.write(e);
			}
			case ServerboundSetCarriedItemPacket p -> {
				JsonObject e = ProbeLog.event("hotbar");
				e.addProperty("slot", p.getSlot());
				ProbeLog.write(e);
			}
			default -> { }
		}
	}

	private static void blockUpdate(BlockPos pos, BlockState state) {
		if (!Sampler.isNear(Vec3.atCenterOf(pos), BLOCK_RADIUS)) return;
		JsonObject e = ProbeLog.event("blockUpdate");
		e.add("pos", Describe.pos(pos));
		e.addProperty("state", Describe.state(state));
		ProbeLog.write(e);
	}

	private static void spawnInfo(JsonObject e, CommonPlayerSpawnInfo info) {
		e.addProperty("dimension", info.dimension().identifier().toString());
		e.addProperty("gameMode", info.gameType().getName());
	}

	/** Los mobs personalizados suelen delatarse por sus sonidos. */
	private static void sound(SoundEvent sound, SoundSource source, Vec3 at, Integer entity) {
		String id = sound.location().toString();
		boolean creature = source == SoundSource.HOSTILE || source == SoundSource.NEUTRAL;
		if (!creature && id.startsWith("minecraft:")) return;
		if (at != null && !Sampler.isNear(at, SOUND_RADIUS)) return;
		JsonObject e = ProbeLog.event("sound");
		e.addProperty("sound", id);
		e.addProperty("source", source.getName());
		if (at != null) e.add("pos", Describe.vec(at));
		if (entity != null) e.addProperty("entity", entity);
		ProbeLog.write(e);
	}

	private static void containerContent(int container, int state, List<ItemStack> items) {
		JsonObject e = ProbeLog.event("content");
		e.addProperty("container", container);
		e.addProperty("state", state);
		e.addProperty("size", items.size());
		JsonObject slots = new JsonObject();
		for (int i = 0; i < items.size(); i++) {
			if (!items.get(i).isEmpty()) slots.add(Integer.toString(i), Describe.item(items.get(i)));
		}
		e.add("slots", slots);
		ProbeLog.write(e);
	}
}
