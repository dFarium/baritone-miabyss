# Atasco de 2 minutos al volver al carril

Corrida `2026-12-30-03-26-21`, W1, ticks 2942 a 5321: **2.380 ticks (119 s) empujando contra un bloque**, sin picar nada.

## Qué pasó (confirmado con la grabación y el código)

1. El worker terminó el tramo y fue a por un objeto, hasta `456.3, 38, 16.7`.
2. Para volver al final del carril camina en línea recta (`LaneController.goBack`).
3. En medio había tres minerales de veta sin picar, en `455,38,16`, `456,38,17` y `455,39,17`: columnas de un tramo que ya se había dado por hecho.
4. `goBack` no pica lo que estorba, esos bloques no están entre los candidatos (solo mira los tramos que faltan) y **no hay límite de tiempo** ni aviso de que no avanza.
5. Salió por casualidad: un objeto cumplió 3.000 ticks (`OLD_ITEM_TICKS`) y pasó a ser destino.

No viene de la capa `Game`: esa lógica no cambió. Es la misma familia que los objetos bloqueados a fin de carril.

## Arreglo

- Al volver al carril, ir a por un objeto o moverse por el sector, se pica lo del propio sector que corta el paso (parámetro `LaneController.WAY_AHEAD`, 1,2 bloques; con 0 no pica).
- Tras 100 ticks andando sin moverse (`LaneController.STUCK_TICKS`) queda un aviso en el registro. Si volvía al carril, pasa al tramo siguiente; si iba a por un objeto, sigue valiendo su propio tope de abandono.

## Resultado en el simulador

El atasco se reproduce en `FullSim`: 2 workers, 4 sectores de 16 × 16 × 5, 24 semillas, tope de 12.000 ticks.

| | Antes | Después |
|---|---|---|
| Semillas clavadas para siempre | 4 | 0 |
| Semillas que acaban con más de 6.000 ticks | 5 | 0 |
| Ticks de las que acaban | 4.420 a 8.641 | 4.283 a 5.593 |
| Semillas paradas por «No se pudo dejar bien la pared» | 0 | 3 |

Las tres de la pared son otro fallo, sin explicar: paran en la fila de arriba (y = 44). Dos de ellas antes se clavaban y no llegaban a la pared; la semilla 9 sí terminaba.

En `simSector` con la grabación `02-29-15` y 20 semillas:

| Ticks del primer sector | Real | Antes, mediana y máximo | Después, mediana y máximo |
|---|---|---|---|
| W1 | 1.826 | 2.060 y 3.650 | 1.842 y 2.006 |
| W2 | 1.846 | 1.868 y 2.049 | 1.867 y 2.059 |

El +19,6 % de W1 que no cuadraba era este mismo atasco: con el arreglo queda en +3,6 %.

## Resultado en el juego

Dos corridas estándar con 2 workers y 4 sectores. Las grabaciones están completas (6 de 6 comprobaciones) y no quedaron restos.

| | `14-13-57` | `14-22-04` |
|---|---|---|
| Bloques por segundo | 21,68 | 22,69 |
| Tiempo | 238 s | 228 s |
| Veces que evaluó un bloque que cortaba el paso, W1 y W2 | 3 y 6 | 6 y 6 |
| Máximo de ticks andando sin moverse, W1 y W2 | 2 y 2 | 1 y 2 |
| Avisos «Sin avanzar» | 0 | 0 |

El banco descarta las dos porque no hay adoquín en los cofres: es la cuota que no cuenta lo de las mochilas, ya anotada en `TODO.md`. La segunda además no quemó nada, como corresponde si no se llega a llenar la cuota de adoquín (hipótesis, sin comprobar).

## Una variante más

Con 96 semillas de la corrida completa apareció otro caso (semilla 83): retrocediendo dentro del carril, en `advance`. Se cubrió igual y ya no se clava ninguna de 192. Después se hicieron otras dos corridas en el juego, `14-36-36` y `14-43-55`, sin avisos ni atascos; ese caso concreto no se sabe si llegó a darse en ellas.
