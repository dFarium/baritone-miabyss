package dev.benchclient.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Los valores que deciden el comportamiento de un worker. Inmutable: cada worker lleva el suyo y sus controladores lo
 * leen al construirse. El archivo solo trae lo que cambia; un nombre desconocido o un valor fuera de rango es un error.
 */
public final class Params {
	/** `safety`: en el juego de verdad no se puede cambiar. */
	public record Spec(String name, Object fallback, double min, double max, List<String> choices, boolean safety,
			String description) {
	}

	private static final Map<String, Spec> CATALOG = new LinkedHashMap<>();

	static {
		add("LaneController.GROUNDED_TICKS", 2, 1, 20, false, "Ticks seguidos en el suelo para darse por posado");
		add("LaneController.STANDOFF", 1.1, 0.3, 4, false, "Distancia a la que se queda de la cara que pica");
		add("LaneController.LOOK_BEHIND", 4, 0, 8, false, "Columnas hacia atrás que todavía revisa");
		add("LaneController.LOOK_AHEAD", 5, 1, 8, false, "Columnas hacia delante que mira para elegir bloque");
		add("LaneController.WATCH_TICKS", 60, 5, 600, false, "Ticks sin avanzar antes de darse por atascado");
		add("LaneController.PICKUP", 1.2, 0.3, 2, false, "Distancia horizontal a la que un objeto se da por recogido");
		add("LaneController.MAX_BACKTRACK", 2, 0, 16, false, "Lo más que retrocede por un objeto durante el carril");
		add("LaneController.SIDE_REACH", 2, 0, 8, false, "Lo más que se aparta a un lado por un objeto");
		add("LaneController.MAX_AHEAD", 2, 0, 16, false, "Lo más que se adelanta por un objeto");
		add("LaneController.MAX_COLLECT_TICKS", 100, 5, 1200, false, "Tope de una persecución de objeto");
		add("LaneController.OLD_ITEM_TICKS", 3000, 100, 5900, false, "Edad desde la que un objeto ya no espera al repaso");
		add("LaneController.LANE_END_REACH", 6, 0, 32, false, "Alcance de la recogida a fin de carril");
		add("LaneController.FORGET_DISTANCE", 16, 4, 128, false, "Distancia desde la que un objeto se olvida");
		add("LaneController.SETTLE_TICKS", 20, 0, 200, false, "Ticks que espera a que se asienten los objetos");
		add("LaneController.MAX_FALL_TICKS", 100, 20, 1200, false, "Tope de una caída");
		add("LaneController.SECTOR_MARGIN", 3, 0, 8, false, "Margen alrededor del sector en que aún recoge");
		add("LaneController.EMBEDDED", 1, 0, 3, false, "Profundidad a la que un objeto se da por metido en la pared");
		add("LaneController.STANDING_REACH", 2.2, 0.5, 4.5, false, "Altura que alcanza sin saltar");
		add("LaneController.JUMPING_REACH", 3.5, 0.5, 6, false, "Altura que alcanza saltando");
		add("LaneController.OVERHANG", 0.15, 0, 0.3, false, "Cuánto puede sobresalir del borde");
		add("LaneController.SECTOR_END_TICKS", 1200, 100, 12000, false, "Tope del repaso final del sector");
		add("LaneController.EDGE", 0.4, 0, 1, false, "Margen junto al borde del carril");
		add("LaneController.DROP_DEPTH", 6, 1, 16, false, "Caída máxima que busca bajando");
		add("LaneController.DROP_ALONG", 4, 0, 16, false, "Recorrido que busca para bajar");
		add("LaneController.MAX_WAIT_TICKS", 12_000, 100, 72000, false, "Tope de espera");
		add("LaneController.CONFIRM_TICKS", 10, 1, 100, false, "Ticks que espera la confirmación del servidor");
		add("LaneController.SETTLED_WALL_TICKS", 20, 0, 200, false, "Ticks quietos antes de revisar la pared");
		add("LaneController.WALL_RETRIES", 3, 0, 20, false, "Veces que la revisión final vuelve a la pared");
		add("LaneController.PASSING_RAYS", 10, 1, 200, false, "Rayos para elegir bloque de paso");
		add("LaneController.REACH_RAYS", 40, 1, 400, false, "Rayos para comprobar que un bloque se alcanza");
		add("LaneController.WAY_AHEAD", 1.2, 0, 4, false, "Lo que mira por delante para picar lo que corta el paso; 0, no pica");
		add("LaneController.GAP_TICKS", 400, 20, 6000, false, "Espera ante un hueco en el suelo antes de parar");
		add("LaneController.STUCK_TICKS", 100, 20, 2400, false, "Ticks andando sin moverse antes de cambiar de plan");
		add("WallRepair.PLACE_TICKS", 4, 1, 40, false, "Espera entre colocar y volver a mirar");
		add("WallRepair.RETRY_TICKS", 20, 1, 200, false, "Espera antes de reintentar una colocación");
		add("WallRepair.COLLECT_TICKS", 10, 0, 100, false, "Espera a que caiga lo que se picó en la pared");
		add("WallRepair.COLLECT_REACH", 4, 1, 16, false, "Distancia a la que va a por lo caído de la pared");
		add("WallRepair.COLLECT_LIMIT", 600, 50, 6000, false, "Tope de la recogida de la pared");
		add("WallRepair.GRAB", 1.2, 0.3, 2, false, "Distancia horizontal a la que da por recogido");
		add("WallRepair.GRAB_HEIGHT", 2.2, 0.5, 4, false, "Altura a la que da por recogido");
		add("WallRepair.WALK_TICKS", 100, 10, 1200, false, "Tope de un paseo hasta un hueco");
		add("WallRepair.ARRIVED", 0.2, 0.05, 1, false, "Distancia a la que se da por llegado");
		add("WallRepair.WAIT_TICKS", 1200, 1, 6000, false, "Espera a que otro jugador se quite del hueco antes de probar igual");
		add("WallRepair.INSET", 0.35, 0, 0.7, false, "Separación de la pared al colocarse");
		add("WallRepair.CLEAR_OF_PIT", 0.8, 0, 3, false, "Separación del pozo");
		add("ItemMemory.GIVE_UP_TICKS", 100, 10, 1200, false, "Ticks tras los que se abandona un objeto");
		add("ItemMemory.REACH", 3, 0.5, 8, false, "Distancia a la que cuenta como intento");
		add("ItemMemory.STUCK_TICKS", 100, 10, 1200, false, "Ticks sin acercarse antes de abandonar");
		add("ItemMemory.PROGRESS", 0.05, 0.001, 1, false, "Avance mínimo que cuenta como acercarse");
		add("MineTask.MOVED", 0.4, 0.05, 2, false, "Desplazamiento que cuenta como haberse movido");
		add("DepositTask.FULL", 3, 1, 36, false, "Casillas libres por debajo de las que va a depositar");
		add("DepositTask.RETRY_TICKS", 300, 20, 6000, false, "Espera antes de reintentar un cofre");
		add("DepositTask.ROUTE_RETRY_TICKS", 40, 1, 2400, false, "Espera antes de volver a buscar camino al depósito");
		add("DepositTask.ROUTE_TRIES", 60, 1, 10000, false, "Búsquedas seguidas sin camino antes de parar");
		add("DepositTask.DRIFT", 0.3, 0.05, 1, false, "Deriva tolerada en el sitio");
		add("DepositTask.STILL", 0.003, 0.0001, 0.1, false, "Movimiento por debajo del que está quieto");
		add("DepositTask.QUEUE", 3.5, 1, 16, false, "Distancia de la cola");
		add("DepositTask.OCCUPIED", 1, 0.2, 4, false, "Distancia a la que un sitio está ocupado");
		add("DepositTask.QUEUE_TICKS", 300, 20, 6000, false, "Tope de espera en la cola");
		add("DepositTask.CHECK_TICKS", 20, 1, 200, false, "Cada cuánto se comprueba");
		add("DepositTask.SPARE", 2, 0, 27, false, "Casillas de reserva");
		add("ConsumeTask.SWAP_TICKS", 3, 1, 40, false, "Espera tras cambiar de casilla");
		add("SafetyTask.STANDBY_TICKS", 100, 1, 1200, true, "Espera en el cuarto seguro");
		add("SafetyTask.CHECK_TICKS", 20, 1, 200, true, "Cada cuánto se comprueba");
		add("SafetyTask.RETRY_TICKS", 200, 20, 2400, true, "Espera antes de reintentar");
		add("SafetyTask.STRANDED_TICKS", 60, 20, 1200, true, "Ticks sin salida antes de avisar");
		add("SafetyTask.THERE", 0.6, 0.1, 2, true, "Distancia a la que está en el sitio");
		add("SafetyTask.DOOR_TICKS", 20, 1, 200, true, "Espera de la puerta");
		add("VisitTask.STAY_TICKS", 40, 1, 600, false, "Ticks que se queda en la visita");
		add("RampTask.AFTER_BREAK_TICKS", 10, 1, 100, false, "Espera tras romper");
		add("RampTask.AFTER_PLACE_TICKS", 20, 1, 100, false, "Espera tras colocar");
		add("RampTask.WATCH_TICKS", 60, 5, 600, false, "Ticks sin avanzar antes de reaccionar");
		add("RampTask.ARRIVED", 0.2, 0.05, 1, false, "Distancia a la que se da por llegado");
		add("RampTask.STUCK_TICKS", 200, 20, 2400, false, "Ticks para darse por atascado");
		add("RampTask.STRIKES", 20, 1, 200, false, "Intentos antes de rendirse");
		add("RampTask.LEAN", 0.75, 0, 1, false, "Cuánto se arrima al escalón");
		add("OrchestratedController.STILL", 0.003, 0.0001, 0.1, false, "Movimiento por debajo del que está quieto");
		add("OrchestratedController.LANE_WIDTH", 3, 1, 5, false, "Ancho de carril en columnas");
		add("OrchestratedController.SCAN_NANOS", 3_000_000_000L, 100000000L, 60000000000L, false, "Cada cuánto revisa el mundo");
		add("OrchestratedController.SCAN_CELLS", 50_000, 1000, 1000000, false, "Casillas por revisión");
		add("OrchestratedController.SCAN_MARGIN", 8, 0, 32, false, "Margen de la revisión");
		add("OrchestratedController.UNASSIGNED_TICKS", 200, 20, 2400, false, "Ticks sin sector antes de avisar");
		add("Travel.NEAR", 1.2, 0.5, 4, false, "Distancia desde la que termina el viaje a mano");
		add("Travel.MAX_TICKS", 1200, 100, 12000, false, "Tope de un viaje");
		add("Travel.TICKS_PER_LEVEL", 20, 0, 200, false, "Ticks extra por nivel de altura");
		add("ThreatMonitor.EVERY", 5, 1, 100, true, "Cada cuántos ticks mira amenazas");
		choice("LaneController.BLOCKED_ITEM", "perseguir", List.of("perseguir", "dejar"),
			"A fin de carril, qué hacer con un objeto sin camino recto despejado: perseguirlo igual o dejarlo para el final");
	}

	public static final Params DEFAULT = new Params(Map.of());

	private final Map<String, Object> changed;

	private Params(Map<String, Object> changed) {
		this.changed = changed;
	}

	private static void add(String name, Number fallback, double min, double max, boolean safety, String description) {
		CATALOG.put(name, new Spec(name, fallback, min, max, List.of(), safety, description));
	}

	private static void choice(String name, String fallback, List<String> choices, String description) {
		CATALOG.put(name, new Spec(name, fallback, 0, 0, choices, false, description));
	}

	public static Map<String, Spec> catalog() {
		return Collections.unmodifiableMap(CATALOG);
	}

	/** `simulated`: en el simulador también se cambian los de seguridad. */
	public static Params parse(JsonObject file, boolean simulated) {
		Map<String, Object> changed = new LinkedHashMap<>();
		for (Map.Entry<String, JsonElement> entry : file.entrySet()) {
			Spec spec = CATALOG.get(entry.getKey());
			if (spec == null) throw new IllegalArgumentException("Parámetro desconocido: " + entry.getKey());
			if (spec.safety && !simulated) {
				throw new IllegalArgumentException(spec.name + " es de seguridad: solo se cambia en el simulador");
			}
			JsonPrimitive value = entry.getValue().getAsJsonPrimitive();
			if (!spec.choices.isEmpty()) {
				if (!spec.choices.contains(value.getAsString())) {
					throw new IllegalArgumentException(spec.name + " admite " + spec.choices + ", no " + value);
				}
				changed.put(spec.name, value.getAsString());
				continue;
			}
			if (!value.isNumber()) throw new IllegalArgumentException(spec.name + " es un número, no " + value);
			double number = value.getAsDouble();
			boolean whole = !(spec.fallback instanceof Double);
			if (number < spec.min || number > spec.max || whole && number != Math.rint(number)) {
				throw new IllegalArgumentException(String.format(Locale.ROOT, "%s fuera de rango: %s (de %s a %s%s)", spec.name,
					value, plain(spec.min), plain(spec.max), whole ? ", entero" : ""));
			}
			changed.put(spec.name, value.getAsNumber());
		}
		return new Params(changed);
	}

	private static String plain(double number) {
		return new java.math.BigDecimal(String.valueOf(number)).stripTrailingZeros().toPlainString();
	}

	private Object value(String name) {
		Spec spec = CATALOG.get(name);
		if (spec == null) throw new IllegalArgumentException("Parámetro desconocido: " + name);
		return changed.getOrDefault(name, spec.fallback);
	}

	public int integer(String name) {
		return ((Number) value(name)).intValue();
	}

	public long longer(String name) {
		return ((Number) value(name)).longValue();
	}

	public double real(String name) {
		return ((Number) value(name)).doubleValue();
	}

	public String text(String name) {
		return (String) value(name);
	}

	/** Todos los valores en uso, para grabarlos. */
	public JsonObject values() {
		JsonObject all = new JsonObject();
		for (String name : CATALOG.keySet()) {
			Object value = value(name);
			if (value instanceof Number number) all.addProperty(name, number);
			else all.addProperty(name, (String) value);
		}
		return all;
	}

	/** La lista completa: nombre, valor, rango y descripción. */
	public String list() {
		StringBuilder text = new StringBuilder("| parámetro | valor | rango | qué decide |\n|---|---|---|---|\n");
		for (Spec spec : CATALOG.values()) {
			text.append("| `").append(spec.name).append("` | ").append(value(spec.name)).append(" | ")
				.append(spec.choices.isEmpty() ? plain(spec.min) + " a " + plain(spec.max) : String.join(", ", spec.choices))
				.append(" | ").append(spec.description).append(spec.safety ? " (seguridad: solo simulador)" : "").append(" |\n");
		}
		return text.toString();
	}

	public static void main(String[] args) {
		System.out.print(DEFAULT.list());
	}
}
