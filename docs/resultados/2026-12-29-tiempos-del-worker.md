# Tiempos del worker por estado

Fecha: 2026-12-29. Pedido del usuario: medir en qué se va el tiempo del worker y optimizar viajes y esperas. La orquestación queda aparte.

Configuración: `--ports=100 --deposito=3 --paredes --picos=2 --cuota=1500 --cuota-cobble=1500 --compactar --seguro --comida=640 --mochilas=4`, a velocidad normal.

| Corrida | Sesión en `bench/runs/` (no va al repositorio) | Informe completo |
|---|---|---|
| 2 workers, 2 × 2, código `810d708` | `2026-12-30-01-35-13-…` | [antes, 2](2026-12-29-perfil-2-workers-antes.md) |
| 8 workers, 4 × 4, código `810d708`, con `--mirar` | `2026-12-30-01-42-32-…` | [antes, 8](2026-12-29-perfil-8-workers-antes.md) |
| 2 workers, 2 × 2, código `757af2a` (cambios) | `2026-12-30-01-59-54-…` | [después, 2](2026-12-29-perfil-2-workers-despues.md) |

## Resultado medido, antes de los cambios

Segundos por sector excavado:

| Grupo | 2 workers | 8 workers |
|---|---|---|
| Minar | 71 | 72 |
| Moverse | 19 | 56 |
| Objetos | 11 | 16 |
| Paredes | 22 | 40 |
| Depósito | 13 | 37 |
| Esperar | 1 | 136 |

- No se parecen: no se promedian. Una sola corrida de cada una.
- Ningún tick sin clasificar (`otro`) en ninguna de las dos.
- `pared-espera` (2 workers): 32,5 s en total. Coincide con las pausas fijas: 23 roturas × 0,5 s + 21 parches × 1 s.
- Viaje al depósito: 26 s de media con 2 workers, 106 s con 8. `depo-lava` es casi la mitad del tiempo de depósito con 8 (30 de 64 s por worker, hasta 103 s en uno).
- `espera-cuarto` con 8 workers: 30 % del tiempo. Es reparto de sectores (rama `reparto-por-tramos`, aparcada).
- Con 2 workers, unos 16 s por worker caminando con un bloque al alcance (estimado por muestreo).
- Elección de objetos: solo el 3 % no fue al más cercano. Orden de paredes: recorrido un 17 % (mineral) y un 29 % (parches) más largo que uno corto; estimación aproximada.

Las dos corridas las descartó el banco:
- 2 workers: 4 viajes para 4 sectores, las mochilas no ahorraron ninguno.
- 8 workers: lo mismo (16 y 16), 7 entregas de más y un repaso que obligó a excavar otra vez.

## Después de los cambios (2 workers, 2 × 2)

Segundos por worker, dos sectores cada uno. Una corrida de cada una: diferencias de 1 o 2 s pueden ser azar.

| | Antes | Después |
|---|---|---|
| Total por worker | 285 | 271 |
| Bloques/s de los dos | 19,9 | 21,5 |
| Paredes | 44,1 | 18,9 |
| de ellos, `pared-espera` | 16,2 | 0,8 |
| Por mineral sacado o hueco tapado | 2,01 | 0,51 |
| Objetos | 22,6 | 30,2 |
| de ellos, `objeto-final-camino` | 10,6 | 21,8 |
| `objeto-camino` | 9,1 | 5,1 |
| `mueve-carril` | 4,6 | 6,0 |

- Salieron más minerales de pared que antes (39 parches frente a 21): las vetas son al azar.
- Sin restos en el suelo, sin roturas fuera del área, sin casillas inalcanzables (antes, 4) y sin sectores rehechos.
- Parte de la recogida de las paredes pasó al repaso final. Paredes y objetos juntos: 66,7 → 49,1 s.
- Picar de camino ayudó al ir a por objetos, pero no en `mueve-carril`: el 76 % de las muestras aún tenía un bloque al alcance. Causa sin averiguar.
- La descartó el banco solo por las mochilas (4 viajes para 4 sectores), igual que la de antes.

## Decisiones del usuario

- Paredes en versión optimista: sin esperar al servidor; si algo se deshace, se rehace.
- Cierre del sector: por cada hueco, romper, parchar y recoger; luego revisión general por si apareció mineral nuevo (por ejemplo, por un vecino); al final, recoger lo que quede. Con los menos ticks posibles.
- Picar mientras se viaja.
- Comparar con otra corrida de 2 workers y 4 sectores igual a la de antes.

Los cambios están en la rama `paredes-sin-pausas` ([docs/11](../11-paredes.md), [docs/03](../03-diseno-controlador.md)).

## Pendiente

- `objeto-final-camino` subió a 21,8 s: ahora es el mayor gasto fuera de picar. Mejorar el orden de la recogida final.
- `mueve-carril`: por qué no se pica lo que está al alcance.
- `depo-lava` con 8 workers: averiguar por qué se espera tanto.
- Por qué las mochilas no ahorran viajes en estas corridas.
- Entregas de repaso de más y el repaso que obligó a excavar otra vez.
- Picar durante los viajes con Baritone (`mueve-sector`): fuera de la primera versión.
