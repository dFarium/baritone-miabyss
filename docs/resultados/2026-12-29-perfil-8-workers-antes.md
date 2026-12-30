# Perfil del worker

Corridas: 2026-12-30-01-42-32/orq-x8-r1

8 workers (cada worker de cada corrida cuenta uno). En total: 5.054 s atribuidos, 16 sectores excavados, 20702 bloques. Huecos (saltos de más de 1 s, fuera de los estados): 0, 0,0 s.

## 1. Tiempo por estado (media de los workers)

| Grupo | Estado | s | mín–máx s | % | % sin esperas | s/sector | s/1.000 bloques |
|---|---|---|---|---|---|---|---|
| **Minar** |  | 143,0 | 69,1–216,9 | 22,5 | 32,5 | 71,5 | 55,2 |
|  | `mina-piedra` | 120,3 | 58,7–181,1 | 18,9 | 27,4 | 60,1 | 46,5 |
|  | `mina-mineral` | 21,7 | 7,6–36,9 | 3,4 | 4,9 | 10,8 | 8,3 |
|  | `mina-servidor` | 0,6 | 0,3–0,9 | 0,1 | 0,1 | 0,3 | 0,2 |
|  | `mina-busca` | 0,5 | 0,2–0,9 | 0,1 | 0,1 | 0,2 | 0,2 |
| **Moverse** |  | 101,2 | 70,0–156,4 | 16,0 | 24,4 | 56,1 | 43,3 |
|  | `mueve-carril` | 6,8 | 2,3–22,2 | 1,1 | 1,6 | 3,4 | 2,7 |
|  | `mueve-baja` | 1,4 | 1,3–1,6 | 0,2 | 0,3 | 0,8 | 0,6 |
|  | `mueve-sector` | 34,8 | 21,4–54,4 | 5,5 | 8,5 | 19,5 | 15,0 |
|  | `mueve-vuelta` | 9,9 | 4,1–15,6 | 1,6 | 2,5 | 5,9 | 4,6 |
|  | `mueve-deposito` | 16,5 | 8,0–28,6 | 2,6 | 3,9 | 9,2 | 7,1 |
|  | `mueve-cofres` | 13,6 | 7,5–19,9 | 2,1 | 3,2 | 7,2 | 5,5 |
|  | `mueve-cuarto` | 18,2 | 6,9–37,1 | 2,9 | 4,5 | 10,1 | 7,8 |
| **Objetos** |  | 30,4 | 14,3–40,1 | 4,8 | 7,1 | 16,4 | 12,7 |
|  | `objeto-camino` | 11,9 | 6,9–20,2 | 1,9 | 2,7 | 6,1 | 4,7 |
|  | `objeto-espera` | 1,9 | 0,2–3,0 | 0,3 | 0,4 | 0,9 | 0,7 |
|  | `objeto-final-camino` | 15,9 | 6,3–21,4 | 2,5 | 3,8 | 9,0 | 7,0 |
|  | `objeto-final-espera` | 0,7 | 0,2–1,3 | 0,1 | 0,2 | 0,3 | 0,3 |
| **Paredes** |  | 79,9 | 32,6–119,8 | 12,6 | 18,0 | 39,9 | 30,8 |
|  | `pared-busca` | 1,2 | 0,6–2,0 | 0,2 | 0,3 | 0,6 | 0,5 |
|  | `pared-camino` | 15,4 | 4,6–23,0 | 2,4 | 3,5 | 7,5 | 5,8 |
|  | `pared-mina` | 5,8 | 2,5–9,8 | 0,9 | 1,3 | 2,9 | 2,3 |
|  | `pared-parcha` | 2,6 | 1,1–3,9 | 0,4 | 0,6 | 1,3 | 1,0 |
|  | `pared-recoge` | 13,3 | 4,5–23,1 | 2,1 | 3,1 | 6,7 | 5,1 |
|  | `pared-espera` | 41,6 | 16,5–64,5 | 6,6 | 9,3 | 20,9 | 16,1 |
| **Depósito** |  | 63,7 | 10,7–144,7 | 10,2 | 14,4 | 37,3 | 28,8 |
|  | `depo-cofre` | 9,8 | 2,5–19,5 | 1,6 | 2,2 | 5,3 | 4,1 |
|  | `depo-mesa` | 4,9 | 2,5–7,4 | 0,8 | 1,1 | 2,5 | 1,9 |
|  | `depo-lava` | 30,3 | 0,0–102,8 | 4,9 | 7,1 | 21,4 | 16,5 |
|  | `depo-mochila` | 14,6 | 0,0–32,0 | 2,3 | 3,0 | 6,0 | 4,6 |
|  | `depo-comida` | 1,8 | 1,7–1,8 | 0,3 | 0,4 | 1,0 | 0,8 |
|  | `depo-cola` | 2,4 | 0,0–5,5 | 0,4 | 0,5 | 1,1 | 0,8 |
| **Consumir** |  | 4,9 | 3,9–5,9 | 0,8 | 1,2 | 2,7 | 2,1 |
|  | `come` | 4,9 | 3,9–5,9 | 0,8 | 1,2 | 2,7 | 2,1 |
| **Repaso** |  | 9,5 | 3,5–14,0 | 1,5 | 2,4 | 5,5 | 4,2 |
|  | `repaso-camino` | 8,7 | 2,9–12,9 | 1,4 | 2,2 | 5,1 | 3,9 |
|  | `repaso-mira` | 0,8 | 0,4–1,4 | 0,1 | 0,2 | 0,4 | 0,3 |
| **Espera** |  | 199,2 | 64,9–408,4 | 31,7 | — | 136,3 | 105,4 |
|  | `espera-sector` | 8,6 | 5,0–11,1 | 1,4 | — | 4,9 | 3,8 |
|  | `espera-cuarto` | 190,6 | 53,8–398,4 | 30,3 | — | 131,4 | 101,6 |

## Tareas: cuánto cuesta cada una

Totales de todos los workers. Vara de medir: un bloque de piedra cuesta 0,051 s de `mina-piedra` y un mineral de dentro del sector 0,100 s de `mina-mineral`. Son solo los ticks golpeando, sin pausas, así que los «bloques de piedra» equivalentes son lo máximo que se habría picado en ese tiempo.

| Tarea | cuántas | media s | mediana s | peor s | unidades | s/unidad | sin provecho | caminando % | actuando % | parado % | ≈ piedra por tarea | ≈ piedra por unidad |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| pared | 17 | 37,6 | 33,0 | 66,3 | 444 | 1,44 | 0 (0,0 s) | 33,9 | 10,5 | 55,6 | 733 | 28,1 |
| objetos | 99 | 2,5 | 1,6 | 13,5 | 1681 | 0,14 | 7 (3,4 s) | 92,8 | 0,3 | 6,9 | 48 | 2,8 |
| depósito | 15 | 105,8 | 67,2 | 258,6 | 206 | 7,70 | 0 (0,0 s) | 20,5 | 26,7 | 52,9 | 2.062 | 150,1 |
| mochila | 13 | 5,2 | 5,7 | 10,8 | 204 | 0,33 | 0 (0,0 s) | 0,0 | 100,0 | 0,0 | 101 | 6,5 |
| repaso | 90 | 0,8 | 0,1 | 4,0 | — | — | — | 91,8 | 0,0 | 8,2 | 16 | — |
| excavar | 108 | 14,0 | 13,8 | 32,4 | 20338 | 0,06 | 27 (191,6 s) | 21,8 | 75,3 | 3,0 | 272 | 1,3 |

Unidades: minerales sacados y huecos tapados (pared), objetos recogidos, montones entregados o guardados (depósito y mochila), bloques (excavar). «Sin provecho» son tareas con 0 unidades: no entran en s/unidad.

### Las 10 más caras por unidad de cada tipo

| Tarea | Worker | segundo | lugar | duración s | unidades | s/unidad |
|---|---|---|---|---|---|---|
| pared | W2 | 539,9 | 495 38 47 | 27,4 | 14 | 1,96 |
| pared | W1 | 270,3 | 479 38 31 | 23,1 | 12 | 1,92 |
| pared | W8 | 102,8 | 498 38 21 | 25,8 | 14 | 1,85 |
| pared | W1 | 89,7 | 459 38 11 | 33,0 | 18 | 1,83 |
| pared | W8 | 611,0 | 510 38 46 | 10,5 | 6 | 1,74 |
| pared | W8 | 269,6 | 509 38 31 | 48,0 | 28 | 1,71 |
| pared | W4 | 106,1 | 497 38 0 | 29,5 | 18 | 1,64 |
| pared | W5 | 90,5 | 450 38 27 | 22,8 | 14 | 1,63 |
| pared | W6 | 99,2 | 473 38 16 | 32,6 | 22 | 1,48 |
| pared | W4 | 421,3 | 507 38 49 | 52,0 | 36 | 1,44 |
| objetos | W5 | 308,3 | 448 38 39 | 12,6 | 2 | 6,30 |
| objetos | W7 | 149,8 | 486 38 31 | 3,6 | 1 | 3,65 |
| objetos | W7 | 306,9 | 487 38 16 | 3,2 | 1 | 3,21 |
| objetos | W3 | 497,4 | 454 38 60 | 1,7 | 1 | 1,70 |
| objetos | W8 | 128,7 | 509 38 26 | 4,0 | 5 | 0,79 |
| objetos | W7 | 100,0 | 494 38 30 | 13,5 | 20 | 0,67 |
| objetos | W2 | 396,1 | 478 38 62 | 1,2 | 2 | 0,60 |
| objetos | W4 | 479,2 | 501 38 61 | 1,2 | 2 | 0,60 |
| objetos | W3 | 367,4 | 452 38 49 | 6,9 | 15 | 0,46 |
| objetos | W4 | 97,9 | 510 38 14 | 8,1 | 18 | 0,45 |
| depósito | W7 | 320,2 | 464 38 15 | 258,6 | 1 | 258,56 |
| depósito | W4 | 492,7 | 491 38 42 | 86,1 | 5 | 17,22 |
| depósito | W8 | 334,2 | 489 38 31 | 244,6 | 21 | 11,65 |
| depósito | W1 | 470,9 | 472 38 23 | 107,8 | 10 | 10,78 |
| depósito | W5 | 333,9 | 448 38 13 | 244,9 | 23 | 10,65 |
| depósito | W4 | 135,7 | 510 38 8 | 51,9 | 5 | 10,38 |
| depósito | W8 | 132,7 | 496 38 25 | 46,4 | 5 | 9,28 |
| depósito | W7 | 153,5 | 487 38 16 | 149,4 | 21 | 7,12 |
| depósito | W3 | 155,7 | 492 38 0 | 150,5 | 24 | 6,27 |
| depósito | W6 | 131,8 | 464 38 25 | 34,4 | 6 | 5,73 |
| mochila | W4 | 480,4 | 508 38 62 | 2,2 | 1 | 2,21 |
| mochila | W8 | 621,5 | 496 38 39 | 2,2 | 1 | 2,19 |
| mochila | W2 | 449,2 | 464 38 60 | 2,4 | 2 | 1,18 |
| mochila | W3 | 499,2 | 448 38 52 | 2,3 | 2 | 1,17 |
| mochila | W5 | 321,5 | 448 38 40 | 2,3 | 2 | 1,17 |
| mochila | W2 | 567,9 | 482 38 63 | 10,8 | 24 | 0,45 |
| mochila | W1 | 449,0 | 497 38 40 | 10,7 | 24 | 0,45 |
| mochila | W8 | 318,5 | 511 38 44 | 5,7 | 24 | 0,24 |
| mochila | W1 | 293,4 | 470 38 32 | 5,7 | 24 | 0,24 |
| mochila | W2 | 390,3 | 478 38 62 | 5,8 | 25 | 0,23 |
| repaso | W3 | 599,6 | 449 38 17 | 4,0 | — | — |
| repaso | W5 | 591,1 | 449 38 33 | 4,0 | — | — |
| repaso | W7 | 592,4 | 481 38 17 | 4,0 | — | — |
| repaso | W6 | 589,5 | 465 38 17 | 3,9 | — | — |
| repaso | W2 | 590,3 | 465 38 49 | 3,9 | — | — |
| repaso | W1 | 595,8 | 497 38 33 | 3,9 | — | — |
| repaso | W2 | 578,7 | 482 38 63 | 3,5 | — | — |
| repaso | W2 | 584,8 | 480 38 49 | 3,0 | — | — |
| repaso | W1 | 635,0 | 495 38 17 | 3,0 | — | — |
| repaso | W8 | 590,4 | 495 38 33 | 3,0 | — | — |
| excavar | W3 | 426,0 | 461 38 62 | 0,5 | 4 | 0,13 |
| excavar | W3 | 3,8 | 450 43 62 | 32,4 | 317 | 0,10 |
| excavar | W4 | 324,2 | 443 38 -1 | 31,9 | 319 | 0,10 |
| excavar | W4 | 3,7 | 509 43 62 | 31,3 | 317 | 0,10 |
| excavar | W7 | 3,7 | 450 43 62 | 30,1 | 317 | 0,09 |
| excavar | W2 | 299,1 | 444 38 -1 | 28,4 | 319 | 0,09 |
| excavar | W8 | 3,7 | 509 43 62 | 27,9 | 318 | 0,09 |
| excavar | W3 | 323,9 | 444 38 -2 | 27,4 | 317 | 0,09 |
| excavar | W6 | 3,7 | 509 43 1 | 27,0 | 317 | 0,09 |
| excavar | W2 | 3,7 | 509 43 1 | 27,0 | 320 | 0,08 |

## 2. Viaje aprovechable (`walk` sin `mina-*`)

| Estado | s por worker | muestras | % `reach: true` | s con alcance (estimado) |
|---|---|---|---|---|
| `mueve-sector` | 34,2 | 465 | 20,0 | 6,8 |
| `mueve-cuarto` | 17,9 | 0 | — | — |
| `mueve-deposito` | 16,2 | 301 | 0,0 | 0,0 |
| `objeto-final-camino` | 15,9 | 511 | 0,0 | 0,0 |
| `pared-camino` | 14,0 | 440 | 0,0 | 0,0 |
| `pared-recoge` | 13,2 | 421 | 0,0 | 0,0 |
| `mueve-cofres` | 12,8 | 215 | 0,0 | 0,0 |
| `objeto-camino` | 11,9 | 384 | 96,9 | 11,5 |
| `mueve-vuelta` | 9,8 | 314 | 0,0 | 0,0 |
| `repaso-camino` | 8,7 | 0 | — | — |
| `mueve-carril` | 6,8 | 213 | 62,9 | 4,3 |
| `objeto-final-espera` | 0,5 | 17 | 0,0 | 0,0 |
| `mueve-baja` | 0,2 | 5 | 100,0 | 0,2 |

### Parado con algo al alcance

| Estado | s parado por worker | muestras | % `reach: true` | s con alcance (estimado) |
|---|---|---|---|---|
| `objeto-espera` | 1,9 | 62 | 100,0 | 1,9 |
| `depo-mochila` | 14,6 | 272 | 8,8 | 1,3 |
| `mueve-baja` | 1,2 | 40 | 100,0 | 1,2 |
| `mina-servidor` | 0,6 | 16 | 100,0 | 0,6 |
| `mina-busca` | 0,5 | 23 | 91,3 | 0,4 |
| `mueve-sector` | 0,7 | 7 | 28,6 | 0,2 |
| `mueve-vuelta` | 0,1 | 4 | 0,0 | 0,0 |
| `mueve-deposito` | 0,3 | 2 | 0,0 | 0,0 |
| `mueve-cofres` | 0,8 | 12 | 0,0 | 0,0 |
| `objeto-final-espera` | 0,1 | 3 | 0,0 | 0,0 |
| `pared-busca` | 1,2 | 29 | 0,0 | 0,0 |
| `pared-camino` | 1,5 | 54 | 0,0 | 0,0 |
| `pared-parcha` | 2,6 | 101 | 0,0 | 0,0 |
| `pared-recoge` | 0,2 | 5 | 0,0 | 0,0 |
| `pared-espera` | 41,6 | 1332 | 0,0 | 0,0 |
| `depo-cofre` | 9,8 | 167 | 0,0 | 0,0 |
| `depo-mesa` | 4,9 | 79 | 0,0 | 0,0 |
| `depo-lava` | 30,3 | 883 | 0,0 | 0,0 |
| `depo-comida` | 1,8 | 57 | 0,0 | 0,0 |
| `depo-cola` | 2,4 | 70 | 0,0 | 0,0 |
| `come` | 4,9 | 61 | 0,0 | 0,0 |
| `repaso-mira` | 0,8 | 10 | 0,0 | 0,0 |

## 3. Minado caminando y parado (s por worker)

| Estado | caminando | parado |
|---|---|---|
| `mina-piedra` | 88,7 | 31,5 |
| `mina-mineral` | 0,0 | 21,7 |
| `mina-servidor` | 0,0 | 0,6 |
| `mina-busca` | 0,0 | 0,5 |

## 4. Distancia recorrida (bloques por worker)

| Estado | bloques |
|---|---|
| `mina-piedra` | 317,4 |
| `mueve-sector` | 186,8 |
| `mueve-cuarto` | 93,4 |
| `mueve-deposito` | 78,8 |
| `objeto-final-camino` | 68,9 |
| `mueve-cofres` | 60,5 |
| `pared-recoge` | 54,0 |
| `pared-camino` | 53,3 |
| `objeto-camino` | 49,5 |
| `repaso-camino` | 47,1 |
| `mueve-vuelta` | 41,4 |
| `mueve-carril` | 27,0 |
| `mina-mineral` | 18,5 |
| `mueve-baja` | 5,2 |
| `objeto-final-espera` | 2,9 |
| `pared-espera` | 2,8 |
| `pared-mina` | 2,1 |
| `repaso-mira` | 1,9 |
| `pared-parcha` | 1,8 |
| `mina-busca` | 1,2 |
| `objeto-espera` | 1,0 |
| `depo-cofre` | 0,9 |
| `mina-servidor` | 0,8 |
| `depo-mesa` | 0,6 |
| `espera-cuarto` | 0,6 |
| `come` | 0,4 |
| `depo-mochila` | 0,3 |
| `depo-lava` | 0,3 |
| `espera-sector` | 0,3 |
| `depo-cola` | 0,3 |
| `depo-comida` | 0,1 |
| `pared-busca` | 0,1 |

## 5. Tramos más largos de un mismo estado

| Estado | Worker | inicio s | duración s | posición |
|---|---|---|---|---|
| `espera-cuarto` | W6 | 184,2 | 394,5 | 442 38 -1 |
| `espera-cuarto` | W7 | 328,4 | 250,4 | 442 38 -2 |
| `espera-cuarto` | W5 | 361,3 | 217,5 | 443 38 -2 |
| `espera-cuarto` | W8 | 374,5 | 153,2 | 445 38 -1 |
| `espera-cuarto` | W2 | 152,2 | 146,9 | 444 38 -1 |
| `espera-cuarto` | W4 | 205,7 | 118,5 | 443 38 -1 |
| `depo-lava` | W3 | 172,3 | 102,8 | 463 38 -2 |
| `depo-lava` | W7 | 172,2 | 102,3 | 463 38 -2 |
| `espera-cuarto` | W1 | 527,4 | 51,3 | 445 38 -2 |
| `espera-cuarto` | W8 | 527,9 | 50,9 | 445 38 -1 |

## 6. Prioridades (todo lo que no es golpear un bloque)

Ritmo actual: 4,07 bloques/s por worker. La última columna es un cálculo, no una medición: cota máxima del ritmo si ese estado costara cero y lo demás no cambiara. Las cotas no se suman.

| Estado | s por worker | s/sector | cota bloques/s | cota de mejora % |
|---|---|---|---|---|
| `espera-cuarto` | 190,6 | 131,4 | 5,78 | 41,9 |
| `depo-lava` | 30,3 | 21,4 | 4,26 | 4,7 |
| `pared-espera` | 41,6 | 20,9 | 4,39 | 7,8 |
| `mueve-sector` | 34,8 | 19,5 | 4,31 | 5,9 |
| `mueve-cuarto` | 18,2 | 10,1 | 4,20 | 3,1 |
| `mueve-deposito` | 16,5 | 9,2 | 4,18 | 2,7 |
| `objeto-final-camino` | 15,9 | 9,0 | 4,18 | 2,6 |
| `pared-camino` | 15,4 | 7,5 | 4,18 | 2,8 |
| `mueve-cofres` | 13,6 | 7,2 | 4,17 | 2,4 |
| `pared-recoge` | 13,3 | 6,7 | 4,17 | 2,4 |
| `objeto-camino` | 11,9 | 6,1 | 4,16 | 2,1 |
| `depo-mochila` | 14,6 | 6,0 | 4,19 | 2,9 |
| `mueve-vuelta` | 9,9 | 5,9 | 4,13 | 1,5 |
| `depo-cofre` | 9,8 | 5,3 | 4,14 | 1,6 |
| `repaso-camino` | 8,7 | 5,1 | 4,13 | 1,4 |
| `espera-sector` | 8,6 | 4,9 | 4,13 | 1,4 |
| `mueve-carril` | 6,8 | 3,4 | 4,12 | 1,2 |
| `pared-mina` | 5,8 | 2,9 | 4,11 | 1,0 |
| `come` | 4,9 | 2,7 | 4,10 | 0,8 |
| `depo-mesa` | 4,9 | 2,5 | 4,11 | 0,9 |
| `pared-parcha` | 2,6 | 1,3 | 4,09 | 0,4 |
| `depo-cola` | 2,4 | 1,1 | 4,09 | 0,4 |
| `depo-comida` | 1,8 | 1,0 | 4,08 | 0,3 |
| `objeto-espera` | 1,9 | 0,9 | 4,08 | 0,3 |
| `mueve-baja` | 1,4 | 0,8 | 4,08 | 0,2 |
| `pared-busca` | 1,2 | 0,6 | 4,08 | 0,2 |
| `repaso-mira` | 0,8 | 0,4 | 4,08 | 0,1 |
| `objeto-final-espera` | 0,7 | 0,3 | 4,08 | 0,1 |
| `mina-servidor` | 0,6 | 0,3 | 4,07 | 0,1 |
| `mina-busca` | 0,5 | 0,2 | 4,07 | 0,1 |

## 7. Elecciones

Totales de todos los workers, no medias. La distancia es en línea recta desde los pies al centro del bloque: el más cercano así no siempre es el mejor (paredes, desniveles). Señala dónde mirar, no es un veredicto.

| Tipo | elecciones | % no al más cercano | bloques de más (media de esas) | caminado (media) | en recta (media) | llegó |
|---|---|---|---|---|---|---|
| `pared` | 222 | 17,1 | 0,9 | 6,3 | 1,5 | 181 |
| `parche` | 222 | 3,2 | 0,6 | 10,6 | 1,1 | 194 |
| `punto` | 168 | 0,6 | 0,5 | 11,8 | 2,8 | 137 |
| `objeto` | 3876 | 2,9 | 0,4 | 0,8 | 0,5 | 2959 |
| `cofre` | 71 | 40,8 | 8,4 | 15,0 | 13,5 | 71 |

«Caminado» y «en recta» van desde la elección hasta llegar al alcance del destino o, si no llega, hasta la siguiente elección del mismo tipo.

### Orden de cada tanda

Aproximado: el orden corto (vecino más próximo y 2-opt, en línea recta) conoce desde el inicio puntos que aparecieron a mitad de la tanda, ignora paredes y el orden real se suma de destino a destino, no por donde caminó.

| Tipo | tandas | puntos | orden real (bloques) | orden corto (bloques) | de más | % de más |
|---|---|---|---|---|---|---|
| `pared` | 17 | 222 | 806,0 | 675,7 | 130,3 | 19,3 |
| `parche` | 17 | 222 | 802,4 | 656,4 | 146,0 | 22,3 |
| `objeto` | 17 | 3340 | 10.593,0 | 3.067,5 | 7.525,5 | 245,3 |

### Las 10 elecciones con más bloques de más

| Tipo | Worker | segundo | posición | elegido | más cercano | de más |
|---|---|---|---|---|---|---|
| `cofre` | W3 | 168,6 | 448 38 -3 | 463 38 -2 | 448 38 -3 | 15,0 |
| `cofre` | W7 | 168,6 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,3 |
| `cofre` | W1 | 512,9 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,2 |
| `cofre` | W2 | 644,7 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,2 |
| `cofre` | W4 | 517,1 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,1 |
| `cofre` | W1 | 490,9 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,1 |
| `cofre` | W8 | 148,9 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,0 |
| `cofre` | W8 | 357,2 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,0 |
| `cofre` | W2 | 622,7 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,0 |
| `cofre` | W1 | 133,8 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 13,9 |
