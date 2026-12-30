package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.core.Walls.Cell;
import dev.benchclient.core.Walls.Cube;
import dev.benchclient.core.Walls.Pos;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WallsTest {
	/** Un sector que es toda el área: x, z de 0 a 15, y de 10 a 14. */
	private static final Cube AREA = new Cube(0, 10, 0, 15, 14, 15);

	/** Todo es piedra salvo el área, ya vaciada, y lo que ponga cada prueba. La grava cae. */
	private static final class Rock implements Walls.World {
		final Map<Pos, Cell> cells = new HashMap<>();
		final List<Pos> mined = new ArrayList<>();
		final List<Pos> filled = new ArrayList<>();
		/** Más lejos del área que esto no se alcanza. */
		int reach = 4;
		boolean stone = true;
		boolean accepts = true;
		int collects;
		int needs;
		/** Lo hecho en orden: `r` romper, `p` poner, `c` recoger. */
		final StringBuilder order = new StringBuilder();
		/** Casillas cuya rotura deshace el servidor, y cuántas veces. */
		final Map<Pos, Integer> restores = new HashMap<>();

		public Cell cell(Pos p) {
			return cells.getOrDefault(p, AREA.contains(p) ? Cell.HOLE : Cell.SOLID);
		}

		void run(Walls walls) {
			for (int i = 0; i < 1000; i++) {
				switch (walls.next(this, stone)) {
					case Walls.Step.Mine(Pos p) -> {
						if (AREA.distance(p) > reach) walls.unreachable(p);
						else {
							Cell was = cell(p);
							walls.broke(p, was == Cell.ORE);
							mined.add(p);
							order.append('r');
							if (restores.merge(p, -1, Integer::sum) < 0) {
								cells.put(p, Cell.HOLE);
								fall(p);
							}
						}
					}
					case Walls.Step.Fill(Pos p) -> {
						walls.placed(p);
						filled.add(p);
						order.append('p');
						if (accepts) cells.put(p, Cell.SOLID);
					}
					case Walls.Step.Collect collect -> {
						collects++;
						order.append('c');
						walls.collected();
					}
					case Walls.Step.NeedStone need -> {
						needs++;
						return;
					}
					case Walls.Step.Done done -> {
						return;
					}
				}
			}
			throw new AssertionError("no termina");
		}

		private void fall(Pos hole) {
			Pos above = new Pos(hole.x(), hole.y() + 1, hole.z());
			if (cell(above) != Cell.LOOSE) return;
			cells.put(above, Cell.HOLE);
			cells.put(hole, Cell.LOOSE);
			fall(above);
		}
	}

	private final Rock rock = new Rock();

	private Walls walls(Cube... openings) {
		return new Walls(AREA, AREA, List.of(openings));
	}

	@Test
	void laParedEsElContornoYElSueloSinTecho() {
		List<Pos> surface = walls().surface();
		assertEquals(4 * 16 * 5 + 16 * 16, surface.size());
		assertTrue(surface.stream().noneMatch(p -> p.y() > AREA.maxY() || AREA.contains(p)));
		// Un sector de una esquina de un área de 2 x 1 y en el piso de arriba: dos caras, ni suelo ni límite con el vecino.
		Cube area = new Cube(0, 0, 0, 31, 9, 15);
		List<Pos> corner = Walls.surface(new Cube(0, 5, 0, 15, 9, 15), area, List.of());
		assertEquals(5 * (16 + 16 + 16), corner.size());
		assertTrue(corner.stream().noneMatch(p -> p.x() == 16 && p.z() >= 0 && p.z() <= 15));
	}

	@Test
	void unHuecoDelSueloSeTapaAntesDeSeguirSacando() {
		Pos first = new Pos(3, AREA.minY() - 1, 3);
		Pos second = new Pos(9, AREA.minY() - 1, 9);
		rock.cells.put(first, Cell.ORE);
		rock.cells.put(second, Cell.ORE);
		Walls walls = walls();
		assertEquals(new Walls.Step.Mine(first), walls.next(rock, true));
		walls.broke(first, true);
		rock.cells.put(first, Cell.HOLE);
		assertEquals(new Walls.Step.Fill(first), walls.next(rock, true));
	}

	@Test
	void unHuecoSinApoyoSeVuelveAProbarAlTaparElDeAlLado() {
		Pos middle = new Pos(6, 12, 16);
		Pos side = new Pos(7, 12, 16);
		rock.cells.put(middle, Cell.HOLE);
		rock.cells.put(side, Cell.HOLE);
		Walls walls = walls();
		walls.next(rock, true);
		walls.unreachable(middle);
		assertEquals(new Walls.Step.Fill(side), walls.next(rock, true));
		walls.placed(side);
		rock.cells.put(side, Cell.SOLID);
		assertEquals(new Walls.Step.Fill(middle), walls.next(rock, true));
	}

	@Test
	void enUnaVetaQueTuerceTapaPrimeroLoDeDetras() {
		// Como la que dejó un hueco encerrado en el juego: la esquina y el fondo están a la misma distancia del área.
		Pos mouth = new Pos(6, 12, 16);
		Pos corner = new Pos(6, 12, 17);
		Pos back = new Pos(7, 12, 17);
		for (Pos p : List.of(mouth, corner, back)) rock.cells.put(p, Cell.ORE);
		rock.run(walls());
		assertEquals(List.of(back, corner, mouth), rock.filled);
	}

	@Test
	void unaVetaQueSubeALaParedDelPisoDeArribaSeSigueSoloUnBloque() {
		Cube area = new Cube(0, 5, 0, 15, 14, 15);
		Cube lower = new Cube(0, 5, 0, 15, 9, 15);
		for (int y = 9; y <= 12; y++) rock.cells.put(new Pos(-1, y, 4), Cell.ORE);
		rock.run(new Walls(lower, area, List.of()));
		assertEquals(Cell.SOLID, rock.cell(new Pos(-1, 9, 4)));
		assertEquals(Cell.SOLID, rock.cell(new Pos(-1, 10, 4)));
		assertEquals(Cell.ORE, rock.cell(new Pos(-1, 11, 4)));
	}

	@Test
	void sacaUnMineralSueltoYTapaElHueco() {
		Pos ore = new Pos(-1, 11, 8);
		rock.cells.put(ore, Cell.ORE);
		rock.run(walls());
		assertEquals(List.of(ore), rock.mined);
		assertEquals(List.of(ore), rock.filled);
		// Una sola, antes de tapar: lo que empuje la piedra lo recoge el repaso del sector.
		assertEquals(1, rock.collects);
		assertNull(Walls.pending(rock, walls().surface()));
	}

	@Test
	void sigueLaVetaHastaDondeAlcanzaYRellenaDeDentroAfuera() {
		for (int i = 0; i < 8; i++) rock.cells.put(new Pos(16 + i, 11, 11), Cell.ORE);
		rock.run(walls());
		assertEquals(4, rock.mined.size());
		assertEquals(rock.mined.reversed(), rock.filled);
		assertEquals(Cell.ORE, rock.cell(new Pos(20, 11, 11)));
	}

	@Test
	void picaLaGravaQueCaeDentroYTapaLoQueDeja() {
		Pos ore = new Pos(-1, 11, 12);
		Pos gravel = new Pos(-1, 12, 12);
		rock.cells.put(ore, Cell.ORE);
		rock.cells.put(gravel, Cell.LOOSE);
		rock.run(walls());
		assertEquals(List.of(ore, ore), rock.mined);
		assertEquals(Cell.SOLID, rock.cell(ore));
		assertEquals(Cell.SOLID, rock.cell(gravel));
	}

	@Test
	void laGravaDeLaParedQueNoHaCaidoSeDeja() {
		rock.cells.put(new Pos(-1, 11, 3), Cell.LOOSE);
		rock.run(walls());
		assertEquals(List.of(), rock.mined);
		assertEquals(List.of(), rock.filled);
	}

	@Test
	void elFluidoSeTapaAntesQueNadaYLoDeDetrasSeDeja() {
		Pos ore = new Pos(16, 11, 2);
		Pos source = new Pos(17, 11, 2);
		Pos behind = new Pos(16, 11, 3);
		rock.cells.put(ore, Cell.ORE);
		rock.cells.put(source, Cell.FLUID);
		rock.cells.put(behind, Cell.ORE);
		rock.run(walls());
		assertEquals(source, rock.filled.getFirst());
		assertEquals(Cell.SOLID, rock.cell(ore));
		assertEquals(Cell.SOLID, rock.cell(source));
	}

	@Test
	void sinPiedraSacaElMineralYPide() {
		rock.cells.put(new Pos(-1, 11, 8), Cell.ORE);
		rock.stone = false;
		Walls walls = walls();
		rock.run(walls);
		assertEquals(1, rock.mined.size());
		assertEquals(1, rock.needs);
		rock.stone = true;
		rock.run(walls);
		assertEquals(1, rock.filled.size());
	}

	@Test
	void cadaHuecoSeTerminaAntesDePasarAlSiguiente() {
		Pos west = new Pos(-1, 11, 8);
		Pos westDeep = new Pos(-2, 11, 8);
		Pos east = new Pos(16, 11, 8);
		for (Pos p : List.of(west, westDeep, east)) rock.cells.put(p, Cell.ORE);
		rock.run(walls());
		// Romper, parchar, recoger; y el siguiente.
		assertEquals("rrppcrpc", rock.order.toString());
		assertEquals(List.of(west, westDeep, east), rock.mined);
		assertEquals(List.of(westDeep, west, east), rock.filled);
	}

	@Test
	void empiezaPorElHuecoMasCercano() {
		Pos west = new Pos(-1, 11, 8);
		Pos east = new Pos(16, 11, 8);
		rock.cells.put(west, Cell.ORE);
		rock.cells.put(east, Cell.ORE);
		assertEquals(new Walls.Step.Mine(east), walls().next(rock, true, new Pos(14, 10, 8)));
	}

	@Test
	void unaRoturaRechazadaSeRehace() {
		Pos ore = new Pos(-1, 11, 8);
		rock.cells.put(ore, Cell.ORE);
		rock.restores.put(ore, 2);
		rock.run(walls());
		assertEquals(List.of(ore, ore, ore), rock.mined);
		assertEquals(Cell.SOLID, rock.cell(ore));
	}

	@Test
	void alCuartoIntentoDeRomperSeDaPorImposible() {
		Pos ore = new Pos(-1, 11, 8);
		rock.cells.put(ore, Cell.ORE);
		rock.restores.put(ore, 100);
		Walls walls = walls();
		rock.run(walls);
		assertEquals(Walls.TRIES, rock.mined.size());
		assertEquals(Cell.ORE, rock.cell(ore));
		assertFalse(walls.work(rock));
	}

	@Test
	void laGravaQueCaeVariasVecesEnLaMismaCasillaNoCuentaComoIntento() {
		Pos ore = new Pos(-1, 10, 12);
		rock.cells.put(ore, Cell.ORE);
		for (int y = 11; y <= 14; y++) rock.cells.put(new Pos(-1, y, 12), Cell.LOOSE);
		rock.run(walls());
		assertEquals(5, rock.mined.size());
		assertNull(Walls.pending(rock, walls().surface()));
	}

	@Test
	void unParcheRechazadoSeRehace() {
		Pos ore = new Pos(-1, 11, 8);
		rock.cells.put(ore, Cell.ORE);
		Walls walls = walls();
		rock.run(walls);
		// El servidor deshace la piedra después de darlo por hecho.
		rock.cells.put(ore, Cell.HOLE);
		assertTrue(walls.work(rock));
		assertEquals(new Walls.Step.Fill(ore), walls.next(rock, true));
	}

	@Test
	void unMineralNuevoTrasTerminarVuelveASerTrabajo() {
		rock.cells.put(new Pos(-1, 11, 8), Cell.ORE);
		Walls walls = walls();
		rock.run(walls);
		assertFalse(walls.work(rock));
		Pos vein = new Pos(16, 12, 3);
		rock.cells.put(vein, Cell.ORE);
		assertTrue(walls.work(rock));
		assertEquals(new Walls.Step.Mine(vein), walls.next(rock, true));
	}

	@Test
	void seRindeAlTercerRechazo() {
		Pos hole = new Pos(-1, 11, 8);
		rock.cells.put(hole, Cell.HOLE);
		rock.accepts = false;
		assertThrows(IllegalStateException.class, () -> rock.run(walls()));
		assertEquals(Walls.TRIES, rock.filled.size());
	}

	@Test
	void losAccesosNiSeSacanNiSeTapan() {
		Cube door = new Cube(0, 10, -1, 2, 12, -1);
		rock.cells.put(new Pos(1, 11, -1), Cell.HOLE);
		rock.cells.put(new Pos(2, 11, -1), Cell.ORE);
		rock.run(walls(door));
		assertEquals(List.of(), rock.mined);
		assertEquals(List.of(), rock.filled);
	}

	@Test
	void unaVetaQueDoblaLaEsquinaYElSueloFinal() {
		Pos west = new Pos(-1, 11, 0);
		Pos corner = new Pos(-1, 11, -1);
		Pos floor = new Pos(7, 9, 8);
		rock.cells.put(west, Cell.ORE);
		rock.cells.put(corner, Cell.ORE);
		rock.cells.put(floor, Cell.ORE);
		rock.run(walls());
		assertTrue(rock.mined.containsAll(List.of(west, corner, floor)));
		assertTrue(rock.filled.containsAll(List.of(west, corner, floor)));
	}

	@Test
	void deUnaCuevaSoloSeTapaLaSuperficie() {
		for (int i = 1; i <= 3; i++) rock.cells.put(new Pos(-i, 11, 8), Cell.HOLE);
		rock.run(walls());
		assertEquals(List.of(new Pos(-1, 11, 8)), rock.filled);
	}

	@Test
	void unHuecoNoDaMasDe64Bloques() {
		rock.reach = 6;
		for (int x = -6; x <= -1; x++) {
			for (int z = 0; z < 16; z++) rock.cells.put(new Pos(x, 11, z), Cell.ORE);
		}
		Walls walls = walls();
		rock.run(walls);
		// Las 16 casillas de la superficie dan al área y se sacan todas; hacia dentro, hasta el tope.
		assertTrue(rock.mined.size() >= Walls.CAP && rock.mined.size() < 6 * 16, "minados " + rock.mined.size());
		assertTrue(walls.capped());
	}
}
