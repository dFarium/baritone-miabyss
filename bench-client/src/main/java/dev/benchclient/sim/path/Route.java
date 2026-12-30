package dev.benchclient.sim.path;

import java.util.List;

/**
 * El resultado de una búsqueda: las casillas, del origen al destino, o el motivo de que no haya. `cost` va en
 * centésimas de tick; `expanded` y `unloaded` (consultas a casillas sin cargar) son para los registros. `remaining` es
 * −1 si la ruta llega; si no, es parcial (acaba al borde de lo cargado) y es lo que se estima que faltará.
 */
public record Route(List<Spot> spots, Failure failure, int cost, int expanded, int unloaded, int remaining) {
	public enum Failure {
		DESTINO_SIN_CARGAR,
		DESTINO_OCUPADO,
		DESTINO_SIN_SUELO,
		SIN_CAMINO,
		/** No hay camino por lo conocido y la búsqueda llegó a casillas sin cargar. */
		SIN_CAMINO_CON_HUECOS_SIN_CARGAR,
		PRESUPUESTO_AGOTADO,
		/** Lo pone el seguidor: hay camino pero no se consigue avanzar. */
		ATASCADO
	}

	public boolean partial() {
		return remaining >= 0;
	}

	public boolean found() {
		return failure == null;
	}
}
