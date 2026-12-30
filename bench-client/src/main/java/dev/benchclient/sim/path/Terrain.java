package dev.benchclient.sim.path;

/**
 * Lo único que el buscador necesita saber de cada casilla. Lo implementan el simulador y el juego: un número por
 * casilla, sin objetos, porque se consulta miles de veces por búsqueda.
 */
@FunctionalInterface
public interface Terrain {
	/** Se puede atravesar. */
	int AIR = 0;
	/** Cubo entero: se pisa y no se atraviesa. */
	int SOLID = 1;
	/** Lava o agua: ni se atraviesa ni se pisa ni se cae en ella. */
	int LIQUID = 2;
	/** No se sabe qué hay: no se supone aire. */
	int UNLOADED = 3;
	/** Cofres y cualquier forma que no se sepa recorrer: ni se atraviesa ni se pisa. */
	int OBSTACLE = 4;
	/** Base de los códigos de puerta; ver `door`. */
	int DOOR = 8;

	/** Lados de la casilla, en orden de giro. */
	int EAST = 0, SOUTH = 1, WEST = 2, NORTH = 3;

	int at(int x, int y, int z);

	/** Una puerta que se puede abrir a mano: `side` es el borde de la casilla donde está ahora la hoja. */
	static int door(int side, boolean open) {
		return DOOR | side | (open ? 4 : 0);
	}

	static boolean isDoor(int code) {
		return code >= DOOR;
	}

	static int side(int code) {
		return code & 3;
	}

	static boolean isOpen(int code) {
		return (code & 4) != 0;
	}
}
