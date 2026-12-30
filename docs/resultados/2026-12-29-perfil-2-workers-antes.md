# Perfil del worker

Corridas: 2026-12-30-01-35-13/orq-x2-r1

2 workers (cada worker de cada corrida cuenta uno). En total: 570 s atribuidos, 4 sectores excavados, 5143 bloques. Huecos (saltos de más de 1 s, fuera de los estados): 2, 2,6 s.

## 1. Tiempo por estado (media de los workers)

| Grupo | Estado | s | mín–máx s | % | % sin esperas | s/sector | s/1.000 bloques |
|---|---|---|---|---|---|---|---|
| **Minar** |  | 141,4 | 139,9–142,9 | 49,6 | 50,1 | 70,7 | 55,0 |
|  | `mina-piedra` | 121,5 | 121,1–121,8 | 42,6 | 43,0 | 60,7 | 47,2 |
|  | `mina-mineral` | 19,0 | 17,0–20,9 | 6,7 | 6,7 | 9,5 | 7,4 |
|  | `mina-servidor` | 0,6 | 0,6–0,7 | 0,2 | 0,2 | 0,3 | 0,2 |
|  | `mina-busca` | 0,4 | 0,4–0,4 | 0,1 | 0,1 | 0,2 | 0,1 |
| **Moverse** |  | 37,3 | 35,2–39,4 | 13,1 | 13,2 | 18,6 | 14,5 |
|  | `mueve-carril` | 4,6 | 3,5–5,6 | 1,6 | 1,6 | 2,3 | 1,8 |
|  | `mueve-baja` | 1,3 | 1,3–1,3 | 0,4 | 0,5 | 0,6 | 0,5 |
|  | `mueve-sector` | 8,4 | 6,8–10,0 | 2,9 | 3,0 | 4,2 | 3,3 |
|  | `mueve-vuelta` | 5,5 | 2,3–8,7 | 1,9 | 1,9 | 2,7 | 2,1 |
|  | `mueve-deposito` | 7,1 | 5,9–8,4 | 2,5 | 2,5 | 3,6 | 2,8 |
|  | `mueve-cofres` | 7,9 | 3,3–12,6 | 2,8 | 2,8 | 4,0 | 3,1 |
|  | `mueve-cuarto` | 2,5 | 0,0–5,0 | 0,9 | 0,9 | 1,3 | 1,0 |
| **Objetos** |  | 22,6 | 21,5–23,7 | 7,9 | 8,0 | 11,3 | 8,8 |
|  | `objeto-camino` | 9,1 | 9,1–9,1 | 3,2 | 3,2 | 4,5 | 3,5 |
|  | `objeto-espera` | 2,2 | 2,1–2,2 | 0,8 | 0,8 | 1,1 | 0,8 |
|  | `objeto-final-camino` | 10,6 | 9,9–11,2 | 3,7 | 3,7 | 5,3 | 4,1 |
|  | `objeto-final-espera` | 0,8 | 0,4–1,3 | 0,3 | 0,3 | 0,4 | 0,3 |
| **Paredes** |  | 44,1 | 30,9–57,4 | 15,5 | 15,6 | 22,1 | 17,2 |
|  | `pared-busca` | 0,4 | 0,4–0,5 | 0,1 | 0,1 | 0,2 | 0,2 |
|  | `pared-camino` | 16,3 | 10,9–21,7 | 5,7 | 5,8 | 8,2 | 6,3 |
|  | `pared-mina` | 1,4 | 0,9–1,9 | 0,5 | 0,5 | 0,7 | 0,5 |
|  | `pared-parcha` | 0,8 | 0,7–1,0 | 0,3 | 0,3 | 0,4 | 0,3 |
|  | `pared-recoge` | 9,0 | 7,5–10,4 | 3,1 | 3,2 | 4,5 | 3,5 |
|  | `pared-espera` | 16,2 | 10,5–21,9 | 5,7 | 5,7 | 8,1 | 6,3 |
| **Depósito** |  | 25,9 | 16,4–35,3 | 9,1 | 9,2 | 12,9 | 10,1 |
|  | `depo-cofre` | 9,4 | 6,6–12,3 | 3,3 | 3,4 | 4,7 | 3,7 |
|  | `depo-mesa` | 3,7 | 2,5–5,0 | 1,3 | 1,3 | 1,9 | 1,4 |
|  | `depo-lava` | 1,2 | 0,0–2,5 | 0,4 | 0,4 | 0,6 | 0,5 |
|  | `depo-mochila` | 9,7 | 5,7–13,8 | 3,4 | 3,5 | 4,9 | 3,8 |
|  | `depo-comida` | 1,7 | 1,7–1,8 | 0,6 | 0,6 | 0,9 | 0,7 |
| **Consumir** |  | 3,9 | 3,9–3,9 | 1,4 | 1,4 | 1,9 | 1,5 |
|  | `come` | 3,9 | 3,9–3,9 | 1,4 | 1,4 | 1,9 | 1,5 |
| **Repaso** |  | 7,2 | 3,2–11,1 | 2,5 | 2,5 | 3,6 | 2,8 |
|  | `repaso-camino` | 6,5 | 2,8–10,3 | 2,3 | 2,3 | 3,3 | 2,5 |
|  | `repaso-mira` | 0,6 | 0,4–0,9 | 0,2 | 0,2 | 0,3 | 0,2 |
| **Espera** |  | 2,5 | 0,0–5,0 | 0,9 | — | 1,3 | 1,0 |
|  | `espera-sector` | 2,5 | 0,0–5,0 | 0,9 | — | 1,3 | 1,0 |

## Tareas: cuánto cuesta cada una

Totales de todos los workers. Vara de medir: un bloque de piedra cuesta 0,051 s de `mina-piedra` y un mineral de dentro del sector 0,102 s de `mina-mineral`. Son solo los ticks golpeando, sin pausas, así que los «bloques de piedra» equivalentes son lo máximo que se habría picado en ese tiempo.

| Tarea | cuántas | media s | mediana s | peor s | unidades | s/unidad | sin provecho | caminando % | actuando % | parado % | ≈ piedra por tarea | ≈ piedra por unidad |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| pared | 4 | 22,1 | 21,3 | 41,7 | 44 | 2,01 | 0 (0,0 s) | 55,2 | 5,0 | 39,8 | 431 | 39,2 |
| objetos | 27 | 1,7 | 1,4 | 5,1 | 438 | 0,10 | 4 (2,7 s) | 88,9 | 0,4 | 10,6 | 33 | 1,9 |
| depósito | 3 | 26,4 | 30,0 | 31,2 | 61 | 1,30 | 0 (0,0 s) | 49,8 | 48,1 | 2,1 | 516 | 25,4 |
| mochila | 3 | 4,6 | 5,7 | 5,8 | 50 | 0,27 | 0 (0,0 s) | 0,0 | 100,0 | 0,0 | 89 | 5,3 |
| repaso | 18 | 0,8 | 0,1 | 4,0 | — | — | — | 91,8 | 0,0 | 8,2 | 15 | — |
| excavar | 25 | 12,7 | 13,4 | 25,2 | 5081 | 0,06 | 4 (12,6 s) | 7,9 | 88,1 | 4,1 | 249 | 1,2 |

Unidades: minerales sacados y huecos tapados (pared), objetos recogidos, montones entregados o guardados (depósito y mochila), bloques (excavar). «Sin provecho» son tareas con 0 unidades: no entran en s/unidad.

### Las 10 más caras por unidad de cada tipo

| Tarea | Worker | segundo | lugar | duración s | unidades | s/unidad |
|---|---|---|---|---|---|---|
| pared | W1 | 206,3 | 462 38 15 | 26,9 | 12 | 2,24 |
| pared | W2 | 88,3 | 476 38 5 | 41,7 | 20 | 2,09 |
| pared | W1 | 86,3 | 460 38 9 | 4,0 | 2 | 1,98 |
| pared | W2 | 253,4 | 479 38 15 | 15,7 | 10 | 1,57 |
| objetos | W2 | 130,0 | 469 38 3 | 3,2 | 4 | 0,80 |
| objetos | W1 | 239,1 | 458 38 29 | 1,1 | 2 | 0,54 |
| objetos | W1 | 90,3 | 451 38 9 | 0,9 | 4 | 0,22 |
| objetos | W2 | 84,6 | 477 38 14 | 3,6 | 17 | 0,21 |
| objetos | W1 | 201,2 | 463 38 30 | 5,1 | 28 | 0,18 |
| objetos | W2 | 249,5 | 477 38 30 | 3,9 | 26 | 0,15 |
| objetos | W2 | 69,0 | 475 38 1 | 1,5 | 11 | 0,14 |
| objetos | W1 | 83,6 | 463 38 14 | 2,7 | 22 | 0,12 |
| objetos | W2 | 204,8 | 469 38 17 | 1,6 | 15 | 0,10 |
| objetos | W2 | 219,3 | 470 38 30 | 1,5 | 17 | 0,09 |
| depósito | W1 | 252,4 | 451 38 4 | 30,0 | 16 | 1,87 |
| depósito | W2 | 133,2 | 479 38 10 | 31,2 | 22 | 1,42 |
| depósito | W1 | 91,2 | 449 38 9 | 18,1 | 23 | 0,79 |
| mochila | W1 | 240,2 | 452 38 31 | 2,2 | 1 | 2,21 |
| mochila | W2 | 269,2 | 466 38 31 | 5,7 | 24 | 0,24 |
| mochila | W1 | 233,2 | 458 38 29 | 5,8 | 25 | 0,23 |
| repaso | W2 | 280,9 | 465 38 17 | 4,0 | — | — |
| repaso | W2 | 274,9 | 466 38 31 | 3,6 | — | — |
| repaso | W2 | 287,4 | 464 38 1 | 3,0 | — | — |
| repaso | W1 | 286,3 | 449 38 14 | 2,9 | — | — |
| repaso | W2 | 278,5 | 471 38 27 | 0,1 | — | — |
| repaso | W1 | 115,8 | 462 38 10 | 0,1 | — | — |
| repaso | W2 | 164,4 | 479 38 9 | 0,1 | — | — |
| repaso | W2 | 284,9 | 471 38 11 | 0,1 | — | — |
| repaso | W2 | 253,4 | 479 38 15 | 0,1 | — | — |
| repaso | W2 | 88,2 | 476 38 5 | 0,1 | — | — |
| excavar | W1 | 185,2 | 460 38 21 | 4,4 | 55 | 0,08 |
| excavar | W2 | 164,5 | 479 38 9 | 25,2 | 318 | 0,08 |
| excavar | W2 | 3,6 | 477 43 1 | 21,1 | 317 | 0,07 |
| excavar | W1 | 68,3 | 460 38 0 | 15,3 | 239 | 0,06 |
| excavar | W1 | 115,9 | 463 38 10 | 20,0 | 317 | 0,06 |
| excavar | W1 | 167,1 | 455 38 31 | 14,7 | 240 | 0,06 |
| excavar | W1 | 3,6 | 450 43 1 | 19,4 | 320 | 0,06 |
| excavar | W2 | 70,5 | 476 38 0 | 14,2 | 238 | 0,06 |
| excavar | W1 | 23,8 | 448 38 15 | 14,2 | 240 | 0,06 |
| excavar | W2 | 55,1 | 473 38 14 | 13,8 | 238 | 0,06 |

## 2. Viaje aprovechable (`walk` sin `mina-*`)

| Estado | s por worker | muestras | % `reach: true` | s con alcance (estimado) |
|---|---|---|---|---|
| `pared-camino` | 15,6 | 125 | 0,0 | 0,0 |
| `objeto-final-camino` | 10,6 | 84 | 0,0 | 0,0 |
| `objeto-camino` | 9,1 | 72 | 97,2 | 8,8 |
| `pared-recoge` | 8,8 | 71 | 0,0 | 0,0 |
| `mueve-sector` | 8,1 | 32 | 43,8 | 3,5 |
| `mueve-cofres` | 7,4 | 24 | 0,0 | 0,0 |
| `mueve-deposito` | 6,9 | 41 | 0,0 | 0,0 |
| `repaso-camino` | 6,5 | 0 | — | — |
| `mueve-vuelta` | 5,4 | 44 | 0,0 | 0,0 |
| `mueve-carril` | 4,6 | 36 | 88,9 | 4,0 |
| `mueve-cuarto` | 2,5 | 0 | — | — |
| `objeto-final-espera` | 0,6 | 4 | 0,0 | 0,0 |
| `mueve-baja` | 0,1 | 0 | — | — |

### Parado con algo al alcance

| Estado | s parado por worker | muestras | % `reach: true` | s con alcance (estimado) |
|---|---|---|---|---|
| `objeto-espera` | 2,2 | 21 | 100,0 | 2,2 |
| `mueve-baja` | 1,2 | 10 | 100,0 | 1,2 |
| `mina-servidor` | 0,6 | 6 | 100,0 | 0,6 |
| `mina-busca` | 0,4 | 2 | 100,0 | 0,4 |
| `mueve-sector` | 0,3 | 1 | 100,0 | 0,3 |
| `mueve-deposito` | 0,2 | 1 | 0,0 | 0,0 |
| `objeto-final-espera` | 0,2 | 1 | 0,0 | 0,0 |
| `pared-busca` | 0,4 | 8 | 0,0 | 0,0 |
| `pared-camino` | 0,8 | 2 | 0,0 | 0,0 |
| `pared-parcha` | 0,8 | 4 | 0,0 | 0,0 |
| `pared-recoge` | 0,2 | 1 | 0,0 | 0,0 |
| `pared-espera` | 16,2 | 130 | 0,0 | 0,0 |
| `depo-cofre` | 9,4 | 53 | 0,0 | 0,0 |
| `depo-mesa` | 3,7 | 20 | 0,0 | 0,0 |
| `depo-mochila` | 9,7 | 56 | 0,0 | 0,0 |
| `depo-comida` | 1,7 | 14 | 0,0 | 0,0 |
| `come` | 3,9 | 32 | 0,0 | 0,0 |
| `repaso-mira` | 0,6 | 2 | 0,0 | 0,0 |

## 3. Minado caminando y parado (s por worker)

| Estado | caminando | parado |
|---|---|---|
| `mina-piedra` | 88,1 | 33,4 |
| `mina-mineral` | 0,0 | 19,0 |
| `mina-servidor` | 0,0 | 0,6 |
| `mina-busca` | 0,0 | 0,4 |

## 4. Distancia recorrida (bloques por worker)

| Estado | bloques |
|---|---|
| `mina-piedra` | 319,3 |
| `pared-camino` | 62,4 |
| `objeto-final-camino` | 53,2 |
| `mueve-sector` | 43,4 |
| `objeto-camino` | 41,9 |
| `mueve-cofres` | 37,6 |
| `pared-recoge` | 36,3 |
| `repaso-camino` | 35,3 |
| `mueve-deposito` | 33,0 |
| `mueve-vuelta` | 24,0 |
| `mueve-carril` | 17,4 |
| `mina-mineral` | 17,0 |
| `mueve-cuarto` | 13,7 |
| `mueve-baja` | 4,8 |
| `objeto-final-espera` | 3,3 |
| `objeto-espera` | 1,5 |
| `pared-mina` | 1,5 |
| `pared-espera` | 1,4 |
| `repaso-mira` | 1,3 |
| `mina-busca` | 1,0 |
| `pared-parcha` | 0,8 |
| `mina-servidor` | 0,8 |
| `depo-cofre` | 0,4 |
| `depo-mochila` | 0,2 |
| `depo-mesa` | 0,2 |
| `come` | 0,2 |
| `depo-comida` | 0,1 |
| `espera-sector` | 0,1 |
| `depo-lava` | 0,1 |

## 5. Tramos más largos de un mismo estado

| Estado | Worker | inicio s | duración s | posición |
|---|---|---|---|---|
| `mueve-vuelta` | W2 | 155,7 | 8,7 | 448 38 -3 |
| `mueve-deposito` | W2 | 133,2 | 8,4 | 479 38 10 |
| `pared-recoge` | W2 | 108,1 | 7,8 | 467 38 1 |
| `pared-recoge` | W1 | 220,4 | 7,5 | 458 38 28 |
| `mina-piedra` | W2 | 8,8 | 6,8 | 466 38 0 |
| `depo-mochila` | W1 | 233,2 | 5,8 | 458 38 29 |
| `depo-mochila` | W1 | 256,2 | 5,8 | 463 38 -2 |
| `depo-mochila` | W2 | 269,2 | 5,7 | 466 38 31 |
| `mina-piedra` | W2 | 209,4 | 5,5 | 472 38 16 |
| `mueve-cuarto` | W1 | 247,4 | 5,0 | 452 38 31 |

## 6. Prioridades (todo lo que no es golpear un bloque)

Ritmo actual: 9,03 bloques/s por worker. La última columna es un cálculo, no una medición: cota máxima del ritmo si ese estado costara cero y lo demás no cambiara. Las cotas no se suman.

| Estado | s por worker | s/sector | cota bloques/s | cota de mejora % |
|---|---|---|---|---|
| `pared-camino` | 16,3 | 8,2 | 9,58 | 6,1 |
| `pared-espera` | 16,2 | 8,1 | 9,58 | 6,1 |
| `objeto-final-camino` | 10,6 | 5,3 | 9,37 | 3,8 |
| `depo-mochila` | 9,7 | 4,9 | 9,35 | 3,6 |
| `depo-cofre` | 9,4 | 4,7 | 9,34 | 3,4 |
| `objeto-camino` | 9,1 | 4,5 | 9,32 | 3,3 |
| `pared-recoge` | 9,0 | 4,5 | 9,32 | 3,2 |
| `mueve-sector` | 8,4 | 4,2 | 9,30 | 3,0 |
| `mueve-cofres` | 7,9 | 4,0 | 9,29 | 2,9 |
| `mueve-deposito` | 7,1 | 3,6 | 9,26 | 2,6 |
| `repaso-camino` | 6,5 | 3,3 | 9,24 | 2,4 |
| `mueve-vuelta` | 5,5 | 2,7 | 9,20 | 2,0 |
| `mueve-carril` | 4,6 | 2,3 | 9,17 | 1,6 |
| `come` | 3,9 | 1,9 | 9,15 | 1,4 |
| `depo-mesa` | 3,7 | 1,9 | 9,15 | 1,3 |
| `espera-sector` | 2,5 | 1,3 | 9,11 | 0,9 |
| `mueve-cuarto` | 2,5 | 1,3 | 9,11 | 0,9 |
| `objeto-espera` | 2,2 | 1,1 | 9,10 | 0,8 |
| `depo-comida` | 1,7 | 0,9 | 9,08 | 0,6 |
| `pared-mina` | 1,4 | 0,7 | 9,07 | 0,5 |
| `mueve-baja` | 1,3 | 0,6 | 9,07 | 0,5 |
| `depo-lava` | 1,2 | 0,6 | 9,07 | 0,4 |
| `pared-parcha` | 0,8 | 0,4 | 9,05 | 0,3 |
| `objeto-final-espera` | 0,8 | 0,4 | 9,05 | 0,3 |
| `repaso-mira` | 0,6 | 0,3 | 9,05 | 0,2 |
| `mina-servidor` | 0,6 | 0,3 | 9,05 | 0,2 |
| `pared-busca` | 0,4 | 0,2 | 9,04 | 0,1 |
| `mina-busca` | 0,4 | 0,2 | 9,04 | 0,1 |

## 7. Elecciones

Totales de todos los workers, no medias. La distancia es en línea recta desde los pies al centro del bloque: el más cercano así no siempre es el mejor (paredes, desniveles). Señala dónde mirar, no es un veredicto.

| Tipo | elecciones | % no al más cercano | bloques de más (media de esas) | caminado (media) | en recta (media) | llegó |
|---|---|---|---|---|---|---|
| `pared` | 25 | 20,0 | 2,1 | 13,5 | 3,8 | 12 |
| `parche` | 23 | 21,7 | 4,0 | 12,8 | 2,5 | 19 |
| `punto` | 23 | 0,0 | — | 11,8 | 5,1 | 19 |
| `objeto` | 918 | 2,7 | 0,4 | 0,6 | 0,5 | 729 |
| `cofre` | 13 | 23,1 | 10,2 | 10,1 | 9,4 | 13 |

«Caminado» y «en recta» van desde la elección hasta llegar al alcance del destino o, si no llega, hasta la siguiente elección del mismo tipo.

### Orden de cada tanda

Aproximado: el orden corto (vecino más próximo y 2-opt, en línea recta) conoce desde el inicio puntos que aparecieron a mitad de la tanda, ignora paredes y el orden real se suma de destino a destino, no por donde caminó.

| Tipo | tandas | puntos | orden real (bloques) | orden corto (bloques) | de más | % de más |
|---|---|---|---|---|---|---|
| `pared` | 4 | 25 | 145,6 | 124,0 | 21,6 | 17,4 |
| `parche` | 3 | 22 | 125,0 | 96,9 | 28,0 | 28,9 |
| `objeto` | 4 | 805 | 2.163,7 | 730,9 | 1.432,8 | 196,0 |

### Las 10 elecciones con más bloques de más

| Tipo | Worker | segundo | posición | elegido | más cercano | de más |
|---|---|---|---|---|---|---|
| `parche` | W2 | 120,3 | 467 38 1 | 481 40 9 | 467 38 -1 | 14,1 |
| `cofre` | W1 | 267,3 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,1 |
| `cofre` | W1 | 272,7 | 463 38 -2 | 448 38 -3 | 458 38 -3 | 9,9 |
| `cofre` | W1 | 252,5 | 451 38 4 | 463 38 -2 | 450 38 -3 | 6,4 |
| `pared` | W2 | 97,9 | 465 38 7 | 480 39 9 | 467 38 -2 | 5,9 |
| `pared` | W2 | 92,6 | 470 38 3 | 465 37 10 | 467 38 -2 | 3,1 |
| `parche` | W2 | 116,1 | 465 38 10 | 467 38 -3 | 467 38 -1 | 2,0 |
| `parche` | W2 | 115,9 | 465 38 10 | 466 38 -3 | 467 38 -1 | 1,9 |
| `objeto` | W2 | 40,0 | 467 38 0 | 470 38 0 | 469 38 0 | 1,7 |
| `pared` | W2 | 90,7 | 475 38 3 | 467 38 -1 | 480 39 9 | 1,1 |
