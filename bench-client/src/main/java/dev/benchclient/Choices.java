package dev.benchclient;

import dev.benchclient.core.Decisions;
import java.util.List;
import java.util.function.ToDoubleFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Lo común a las decisiones de `bloque` de la grabación. Solo anota: no lanza rayos ni cambia nada. */
final class Choices {
	private Choices() {}

	/**
	 * `ordered`: en el orden en que se prueban; `chosen`: el que se golpea, o −1; `tried`: a cuántos se les buscó
	 * línea de visión; `keys`: lo que ordena la lista, sin el desempate.
	 */
	@SafeVarargs
	static void blocks(String slot, Vec3 eye, List<BlockPos> ordered, int chosen, int tried, ToDoubleFunction<BlockPos>... keys) {
		if (!Decisions.on() || ordered.isEmpty()) return;
		Decisions.Builder decision = Decisions.of("bloque", "primero-a-la-vista@1").slot(slot).from(eye.x, eye.y, eye.z).en("para", slot);
		for (int i = 0; i < ordered.size(); i++) {
			BlockPos pos = ordered.get(i);
			double[] score = new double[keys.length + 1];
			for (int k = 0; k < keys.length; k++) score[k] = keys[k].applyAsDouble(pos);
			score[keys.length] = i;
			Decisions.Candidate candidate = decision.candidate().id("p", new int[] {pos.getX(), pos.getY(), pos.getZ()}).score(score);
			if (i == chosen) decision.chose(candidate).ref(ref(pos));
			else candidate.discard(i < tried ? "sin línea de visión" : "sin evaluar");
		}
		if (chosen < 0) decision.none("ninguno a la vista");
		decision.commit();
	}

	/** Con esto se cierra la decisión cuando el bloque cambia como se quería. */
	static String ref(BlockPos pos) {
		return "bloque:" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
	}
}
