package dev.benchclient;

import dev.benchclient.core.Decisions;
import dev.benchclient.core.Threats;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Mira las entidades que el cliente ya conoce, sin enviar nada. */
final class ThreatMonitor {
	/** Cada cuántos ticks se mira: 4 veces por segundo. */
	private static final int EVERY = 5;
	/** Un `item_display` no tiene tamaño: se mira también medio bloque por encima de su punto. */
	private static final double DISPLAY_HEIGHT = 0.5;

	private final Minecraft mc;
	private int ticks;
	/** La amenaza más cercana de la última mirada, o null. */
	private Threats.Sighting threat;
	private List<Threats.Sighting> seenAll;

	ThreatMonitor(Minecraft mc) {
		this.mc = mc;
	}

	/** Una vez por tick. */
	Threats.Sighting look() {
		if (ticks++ % EVERY != 0) return threat;
		LocalPlayer player = mc.player;
		List<Threats.Piece> pieces = new ArrayList<>();
		threat = null;
		seenAll = Decisions.on() ? new ArrayList<>() : null;
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (entity instanceof Player) continue;
			double distance = player.distanceTo(entity);
			if (distance > Threats.SIGHT) continue;
			if (entity instanceof Display.ItemDisplay display) {
				var state = display.itemRenderState();
				if (state == null) continue;
				var model = state.itemStack().get(DataComponents.ITEM_MODEL);
				String mob = model == null ? null : Threats.mob(model.toString()).orElse(null);
				if (mob == null || !Threats.dangerous(mob)) continue;
				pieces.add(new Threats.Piece(mob, entity.getVehicle() == null ? -1 : entity.getVehicle().getId(),
					entity.getX(), entity.getY(), entity.getZ(), distance, visible(player, entity.position(), DISPLAY_HEIGHT)));
			} else if (entity instanceof Enemy && !(entity instanceof LivingEntity living && living.isDeadOrDying())) {
				keep(new Threats.Sighting(entity.getType().toShortString(), distance, visible(player, entity.position(), entity.getBbHeight() * 0.8)));
			}
		}
		Threats.group(pieces).forEach(this::keep);
		if (seenAll != null) note();
		return threat;
	}

	/** Para la grabación: todo lo visto en esta mirada; gana la amenaza más cercana. */
	private void note() {
		if (seenAll.isEmpty()) return;
		Decisions.Builder decision = Decisions.of("seguridad", "amenaza-mas-cercana@1").slot("amenazas");
		int order = 0;
		for (Threats.Sighting sighting : seenAll) {
			Decisions.Candidate candidate = decision.candidate().id("mob", sighting.mob()).id("n", order)
				.with("distancia", sighting.distance()).id("visible", sighting.visible()).score(sighting.distance(), order++);
			if (sighting.equals(threat)) decision.chose(candidate);
			else if (!sighting.threatens()) candidate.discard("lejos o tapado");
		}
		if (threat == null) decision.none("ninguno amenaza");
		decision.commit();
	}

	private void keep(Threats.Sighting sighting) {
		if (seenAll != null) seenAll.add(sighting);
		if (sighting.threatens() && (threat == null || sighting.distance() < threat.distance())) threat = sighting;
	}

	/** Rayo libre entre los ojos y el punto, o algo por encima de él. */
	private boolean visible(LocalPlayer player, Vec3 at, double height) {
		return clear(player, at.add(0, height, 0)) || clear(player, at.add(0, 0.1, 0));
	}

	private boolean clear(LocalPlayer player, Vec3 point) {
		return mc.level.clip(new ClipContext(player.getEyePosition(), point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
			.getType() == HitResult.Type.MISS;
	}
}
