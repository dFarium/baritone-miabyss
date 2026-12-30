package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ParamsTest {
	private static JsonObject json(String text) {
		return JsonParser.parseString(text).getAsJsonObject();
	}

	/** `cab-constantes.json` sale de la cabecera de una grabación anterior a que hubiera parámetros. */
	@Test
	void sinArchivoValeLoMismoQueAntes() throws Exception {
		try (var in = new InputStreamReader(getClass().getResourceAsStream("/cab-constantes.json"), StandardCharsets.UTF_8)) {
			JsonObject before = JsonParser.parseReader(in).getAsJsonObject();
			for (String name : before.keySet()) {
				assertEquals(before.get(name).getAsDouble(), Params.DEFAULT.real(name), 1e-12, name);
			}
		}
	}

	@Test
	void unNombreDesconocidoOFueraDeRangoEsUnError() {
		assertThrows(IllegalArgumentException.class, () -> Params.parse(json("{\"LaneController.NADA\":1}"), true));
		assertThrows(IllegalArgumentException.class, () -> Params.parse(json("{\"LaneController.STANDOFF\":99}"), true));
		assertThrows(IllegalArgumentException.class, () -> Params.parse(json("{\"LaneController.LOOK_AHEAD\":2.5}"), true));
		assertThrows(IllegalArgumentException.class, () -> Params.parse(json("{\"LaneController.BLOCKED_ITEM\":\"otro\"}"), true));
	}

	@Test
	void losDeSeguridadSoloSeCambianEnElSimulador() {
		JsonObject file = json("{\"SafetyTask.DOOR_TICKS\":5}");
		assertEquals(5, Params.parse(file, true).integer("SafetyTask.DOOR_TICKS"));
		assertThrows(IllegalArgumentException.class, () -> Params.parse(file, false));
	}

	@Test
	void cadaDefectoEstaDentroDeSuRango() {
		Params.parse(Params.DEFAULT.values(), true);
	}
}
