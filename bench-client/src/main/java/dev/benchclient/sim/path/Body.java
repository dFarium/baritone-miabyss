package dev.benchclient.sim.path;

import dev.benchclient.sim.Keys;
import java.util.List;

/** El jugador que mueve el seguidor: lo que se ve de él y lo que se le puede pedir en un tick. */
public interface Body {
	double x();

	double y();

	double z();

	/** Velocidad como la guarda el juego: la del final del tick, ya con el roce. */
	double vx();

	double vz();

	boolean onGround();

	float yaw();

	/** Teclas y giro (grados, como en el juego) de este tick. */
	void drive(Keys keys, float yaw);

	/** Usar la puerta de esa casilla. */
	void openDoor(Spot door);

	/** Posiciones {x, y, z} de los demás jugadores a la vista. */
	default List<double[]> others() {
		return List.of();
	}
}
