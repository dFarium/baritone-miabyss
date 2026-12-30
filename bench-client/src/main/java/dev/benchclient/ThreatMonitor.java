package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.core.Decisions;
import dev.benchclient.core.Threats;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Mira las entidades que el cliente ya conoce, sin enviar nada. */
final class ThreatMonitor {
	/** Cada cuántos ticks se mira: 4 veces por segundo. */
	private final int EVERY;
	/** Un `item_display` no tiene tamaño: se mira también medio bloque por encima de su punto. */
	private static final double DISPLAY_HEIGHT = 0.5;

	private final Game mc;
	private int ticks;
	/** La amenaza más cercana de la última mirada, o null. */
	private Threats.Sighting threat;
	private List<Threats.Sighting> seenAll;

	ThreatMonitor(Game mc) {
		Params params = mc.params();
		EVERY = params.integer("ThreatMonitor.EVERY");
		this.mc = mc;
	}

	/** Una vez por tick. */
	Threats.Sighting look() {
		if (ticks++ % EVERY != 0) return threat;
		Game.Body player = mc.player();
		List<Threats.Piece> pieces = new ArrayList<>();
		threat = null;
		seenAll = Decisions.on() ? new ArrayList<>() : null;
		for (Game.Seen entity : mc.level().threats()) {
			double distance = entity.distance();
			if (distance > Threats.SIGHT) continue;
			Vec3 at = entity.position();
			if (entity.model() != null) {
				String mob = Threats.mob(entity.model()).orElse(null);
				if (mob == null || !Threats.dangerous(mob)) continue;
				pieces.add(new Threats.Piece(mob, entity.vehicle(), at.x, at.y, at.z, distance, visible(player, at, DISPLAY_HEIGHT)));
			} else {
				keep(new Threats.Sighting(entity.type(), distance, visible(player, at, entity.height() * 0.8)));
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
	private boolean visible(Game.Body player, Vec3 at, double height) {
		return clear(player, at.add(0, height, 0)) || clear(player, at.add(0, 0.1, 0));
	}

	private boolean clear(Game.Body player, Vec3 point) {
		return player.clip(player.getEyePosition(), point, ClipContext.Block.COLLIDER)
			.getType() == HitResult.Type.MISS;
	}
}
