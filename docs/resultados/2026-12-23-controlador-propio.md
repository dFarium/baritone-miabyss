# Controlador propio: primeras mediciones

Fecha: 2026-12-23. Minecraft 26.3, Paper local, 245 ms, pico de netherite con Eficiencia V. Carriles de 3 × 3 y una sola pasada, salvo donde se indica.
Todas las corridas son válidas, 3 por escenario, con 4 instancias a la vez. Datos: `bench/runs/2026-12-24-00-55-P-x4` y `2026-12-24-01-00-A-x4` (fuera de git).

## Ritmo, en ventanas de 60 s

| Escenario | Controlador | Bloques/s (mín.–máx.) |
|---|---|---:|
| Piedra, Haste II | `propio` | **19,30** (19,30–19,30) |
| Piedra, Haste II | `baritone-ajustado` | 8,63 (8,57–8,63) |
| Con 9 % de minerales, Haste II | `propio` | 16,89 (16,84–16,89) |
| Sector 16 × 16 hasta vaciarlo, Haste II | `propio` | 17,11 (17,10–17,11), **0 restos** |
| Piedra, sin Haste | `propio` | 7,77 (7,76–7,77) |
| Referencia sin desplazarse, Haste II | `rafaga` | 20,02 sin traslados |

- Es 2,2 veces el ritmo de Baritone en la misma ventana. Supera la meta de 15 bloques/s y del 25 % de mejora (docs/03, sección 10).
- 0 bloques rotos fuera del área en todas las corridas.
- Con minerales, el servidor rechazó 1 o 2 roturas de unas 1.000 por corrida. Está por revisar. En piedra, ninguna.
- `rafaga` se repitió con el teletransporte corregido: 0 bloques revertidos, frente al 1,7 % anterior.

## Paquetes enviados

| Controlador, Haste II y 245 ms | Por segundo | Por bloque |
|---|---:|---:|
| `propio` | 73,6 | 3,8 |
| `baritone-ajustado` | 51,9 | 6,0 |

El controlador propio envía un 42 % más por segundo, porque rompe más del doble, pero un 37 % menos por bloque. 

### Frente a una persona

El usuario minó a mano 16 s seguidos con Haste II en el servidor real (1.21.11, con su modpack). `mining-probe` 0.1.2 solo contó los paquetes. Registro: `2026-12-23_22-20-03.jsonl`, en su instancia.

| | Paquetes por segundo | Por tick: mediana, p95, máximo | Roturas/s |
|---|---:|---:|---:|
| Usuario a mano, 16 s | **77,0** | 4, 5, 7 | 13,1 |
| `propio` 3 × 5, peor tramo de 16 s | **70,3** | 3, 4, 6 | — |
| `propio` 3 × 5, corrida completa | 67,6 | | 18,9 |
| `propio` 3 × 3, peor tramo de 16 s | 75,0 | 4, 4, 6 | — |

En esta muestra, un worker envía menos paquetes que el usuario minando a mano. Es una sola muestra corta, con otra versión del juego y otros mods. Se comparan cantidades, no tipos ni tamaños. El requisito vale por worker: 8 a la vez suman 8 veces esa cifra.

## La ventana importa con Baritone

Baritone es más rápido en el primer minuto (8,60–8,68) que en los dos siguientes (7,77–8,17). Por eso las corridas de 180 s de la fase A dan 8,29 y las de 60 s, 8,63. **Solo se comparan ventanas de la misma duración.** El controlador propio aún no se ha medido durante 180 s.

## Varias instancias a la vez

En los 4 escenarios, 4 instancias dan lo mismo que una (diferencia menor del 0,2 %, con una corrida en solitario por escenario). La memoria libre bajó a 2,4 GB: es el límite con 32 GB.

## Límites

- Sin caída de objetos, sin mobs y sin los plugins del servidor real.

## Varias pasadas seguidas y alto de pasada

Bloque de 17 × 17 × 15 (4.335 bloques) vaciado entero, Haste II y 245 ms. **Una sola corrida por forma**; las repeticiones están pendientes. Datos: `bench/runs/2026-12-24-01-04-H-x4`.

| Carril (ancho × alto) | Bloques/s | Metros caminados | Paquetes por segundo |
|---|---:|---:|---:|
| 3 × 3 | 18,68 | 513 | 71,8 |
| 3 × 5 | 18,91 | 330 | 67,6 |
| 5 × 3 | 19,00 | 374 | 66,9 |
| 5 × 5 | 19,13 | 228 | 64,1 |

- Las cuatro dejan 0 restos, 0 roturas fuera del área y 0 bloques revertidos. La bajada entre pasadas funciona, y también el último carril de 2 de ancho.
- Pasar de 3 a 5 de alto ahorra un 36 % de camino. En velocidad la diferencia es de un 1 %, por confirmar con las repeticiones.
- **Se adopta 3 × 5 de momento**, como pidió el usuario. 5 × 5 depende de la prueba de recogida: los objetos de los lados caen más lejos.

## Límite de instancias

Con 8 parejas de servidor y juego, la memoria libre cayó a 0,5 GB durante el arranque y el freno cerró todo. Con 32 GB, una pareja por instancia no llega a 8: hace falta un solo servidor para todos los clientes.
