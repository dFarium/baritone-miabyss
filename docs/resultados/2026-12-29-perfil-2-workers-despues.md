# Perfil del worker

Corridas: 2026-12-30-01-59-54/orq-x2-r1

2 workers (cada worker de cada corrida cuenta uno). En total: 541 s atribuidos, 4 sectores excavados, 5159 bloques. Huecos (saltos de más de 1 s, fuera de los estados): 0, 0,0 s.

## 1. Tiempo por estado (media de los workers)

| Grupo | Estado | s | mín–máx s | % | % sin esperas | s/sector | s/1.000 bloques |
|---|---|---|---|---|---|---|---|
| **Minar** |  | 143,6 | 142,1–145,0 | 53,0 | 53,5 | 71,8 | 55,7 |
|  | `mina-piedra` | 119,6 | 119,6–119,7 | 44,2 | 44,6 | 59,8 | 46,4 |
|  | `mina-mineral` | 23,0 | 21,8–24,2 | 8,5 | 8,6 | 11,5 | 8,9 |
|  | `mina-servidor` | 0,9 | 0,5–1,3 | 0,3 | 0,3 | 0,4 | 0,3 |
|  | `mina-busca` | 0,1 | 0,0–0,2 | 0,0 | 0,0 | 0,0 | 0,0 |
| **Moverse** |  | 38,6 | 36,6–40,6 | 14,3 | 14,4 | 19,3 | 15,0 |
|  | `mueve-carril` | 6,0 | 4,1–7,9 | 2,2 | 2,2 | 3,0 | 2,3 |
|  | `mueve-baja` | 1,3 | 1,3–1,3 | 0,5 | 0,5 | 0,6 | 0,5 |
|  | `mueve-sector` | 7,9 | 5,6–10,3 | 2,9 | 3,0 | 4,0 | 3,1 |
|  | `mueve-vuelta` | 5,6 | 2,3–8,9 | 2,1 | 2,1 | 2,8 | 2,2 |
|  | `mueve-deposito` | 7,0 | 5,3–8,8 | 2,6 | 2,6 | 3,5 | 2,7 |
|  | `mueve-cofres` | 8,3 | 3,3–13,2 | 3,0 | 3,1 | 4,1 | 3,2 |
|  | `mueve-cuarto` | 2,5 | 0,0–5,0 | 0,9 | 0,9 | 1,3 | 1,0 |
| **Objetos** |  | 30,2 | 29,3–31,1 | 11,2 | 11,3 | 15,1 | 11,7 |
|  | `objeto-camino` | 5,1 | 4,1–6,1 | 1,9 | 1,9 | 2,5 | 2,0 |
|  | `objeto-espera` | 2,5 | 2,2–2,8 | 0,9 | 0,9 | 1,2 | 1,0 |
|  | `objeto-final-camino` | 21,8 | 20,3–23,4 | 8,1 | 8,1 | 10,9 | 8,5 |
|  | `objeto-final-espera` | 0,8 | 0,8–0,8 | 0,3 | 0,3 | 0,4 | 0,3 |
| **Paredes** |  | 18,9 | 12,6–25,3 | 7,0 | 7,0 | 9,5 | 7,3 |
|  | `pared-busca` | 0,7 | 0,4–1,0 | 0,3 | 0,3 | 0,4 | 0,3 |
|  | `pared-camino` | 10,3 | 8,0–12,6 | 3,8 | 3,9 | 5,2 | 4,0 |
|  | `pared-mina` | 2,7 | 1,4–4,1 | 1,0 | 1,0 | 1,4 | 1,1 |
|  | `pared-parcha` | 1,7 | 1,0–2,4 | 0,6 | 0,6 | 0,9 | 0,7 |
|  | `pared-recoge` | 2,6 | 1,4–3,9 | 1,0 | 1,0 | 1,3 | 1,0 |
|  | `pared-espera` | 0,8 | 0,3–1,2 | 0,3 | 0,3 | 0,4 | 0,3 |
| **Depósito** |  | 25,8 | 16,4–35,2 | 9,5 | 9,6 | 12,9 | 10,0 |
|  | `depo-cofre` | 9,8 | 6,5–13,0 | 3,6 | 3,6 | 4,9 | 3,8 |
|  | `depo-mesa` | 3,7 | 2,5–5,0 | 1,4 | 1,4 | 1,9 | 1,4 |
|  | `depo-lava` | 0,7 | 0,0–1,5 | 0,3 | 0,3 | 0,4 | 0,3 |
|  | `depo-mochila` | 9,8 | 5,7–14,0 | 3,6 | 3,7 | 4,9 | 3,8 |
|  | `depo-comida` | 1,8 | 1,8–1,8 | 0,7 | 0,7 | 0,9 | 0,7 |
| **Consumir** |  | 3,9 | 3,8–3,9 | 1,4 | 1,4 | 1,9 | 1,5 |
|  | `come` | 3,9 | 3,8–3,9 | 1,4 | 1,4 | 1,9 | 1,5 |
| **Repaso** |  | 7,2 | 3,2–11,2 | 2,7 | 2,7 | 3,6 | 2,8 |
|  | `repaso-camino` | 6,6 | 2,8–10,4 | 2,4 | 2,5 | 3,3 | 2,6 |
|  | `repaso-mira` | 0,6 | 0,4–0,8 | 0,2 | 0,2 | 0,3 | 0,2 |
| **Espera** |  | 2,5 | 0,0–5,0 | 0,9 | — | 1,3 | 1,0 |
|  | `espera-sector` | 2,5 | 0,0–5,0 | 0,9 | — | 1,3 | 1,0 |

## Tareas: cuánto cuesta cada una

Totales de todos los workers. Vara de medir: un bloque de piedra cuesta 0,051 s de `mina-piedra` y un mineral de dentro del sector 0,101 s de `mina-mineral`. Son solo los ticks golpeando, sin pausas, así que los «bloques de piedra» equivalentes son lo máximo que se habría picado en ese tiempo.

| Tarea | cuántas | media s | mediana s | peor s | unidades | s/unidad | sin provecho | caminando % | actuando % | parado % | ≈ piedra por tarea | ≈ piedra por unidad |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| pared | 4 | 9,5 | 9,4 | 16,5 | 74 | 0,51 | 0 (0,0 s) | 63,2 | 23,5 | 13,2 | 185 | 10,0 |
| objetos | 31 | 2,2 | 1,0 | 9,1 | 327 | 0,20 | 6 (1,4 s) | 83,5 | 9,2 | 7,3 | 43 | 4,0 |
| depósito | 3 | 26,5 | 29,5 | 31,7 | 66 | 1,21 | 0 (0,0 s) | 50,4 | 47,5 | 2,2 | 517 | 23,5 |
| mochila | 3 | 4,6 | 5,7 | 5,8 | 51 | 0,27 | 0 (0,0 s) | 0,0 | 100,0 | 0,0 | 90 | 5,3 |
| repaso | 18 | 0,8 | 0,1 | 3,9 | — | — | — | 91,9 | 0,0 | 8,1 | 16 | — |
| excavar | 28 | 11,3 | 11,8 | 29,1 | 4935 | 0,06 | 3 (9,6 s) | 8,2 | 87,8 | 4,0 | 221 | 1,2 |

Unidades: minerales sacados y huecos tapados (pared), objetos recogidos, montones entregados o guardados (depósito y mochila), bloques (excavar). «Sin provecho» son tareas con 0 unidades: no entran en s/unidad.

### Las 10 más caras por unidad de cada tipo

| Tarea | Worker | segundo | lugar | duración s | unidades | s/unidad |
|---|---|---|---|---|---|---|
| pared | W1 | 212,7 | 464 38 14 | 10,0 | 15 | 0,67 |
| pared | W1 | 92,0 | 460 38 4 | 2,6 | 5 | 0,52 |
| pared | W2 | 90,1 | 464 38 12 | 8,8 | 17 | 0,51 |
| pared | W2 | 227,6 | 478 38 14 | 16,5 | 37 | 0,45 |
| objetos | W2 | 244,1 | 479 38 24 | 5,6 | 3 | 1,88 |
| objetos | W2 | 183,1 | 473 38 15 | 0,9 | 1 | 0,90 |
| objetos | W2 | 27,4 | 467 38 12 | 1,5 | 2 | 0,76 |
| objetos | W1 | 205,1 | 463 38 31 | 7,5 | 10 | 0,75 |
| objetos | W1 | 94,6 | 453 38 5 | 5,0 | 7 | 0,71 |
| objetos | W1 | 222,6 | 450 38 29 | 4,2 | 6 | 0,71 |
| objetos | W2 | 98,8 | 477 38 2 | 7,7 | 14 | 0,55 |
| objetos | W2 | 265,7 | 472 38 11 | 1,0 | 2 | 0,52 |
| objetos | W2 | 178,3 | 468 38 16 | 1,2 | 4 | 0,29 |
| objetos | W2 | 180,7 | 471 38 15 | 1,1 | 6 | 0,18 |
| depósito | W2 | 106,6 | 478 38 15 | 31,7 | 22 | 1,44 |
| depósito | W1 | 239,3 | 448 38 1 | 29,5 | 23 | 1,28 |
| depósito | W1 | 99,6 | 450 38 6 | 18,3 | 21 | 0,87 |
| mochila | W1 | 226,9 | 460 38 24 | 2,3 | 2 | 1,17 |
| mochila | W2 | 249,8 | 464 38 31 | 5,7 | 24 | 0,24 |
| mochila | W1 | 199,3 | 462 38 31 | 5,8 | 25 | 0,23 |
| repaso | W2 | 261,8 | 465 38 17 | 3,9 | — | — |
| repaso | W2 | 255,6 | 464 38 31 | 3,7 | — | — |
| repaso | W2 | 270,1 | 464 38 1 | 3,0 | — | — |
| repaso | W1 | 272,7 | 449 38 14 | 2,9 | — | — |
| repaso | W2 | 266,7 | 477 38 12 | 0,1 | — | — |
| repaso | W1 | 117,9 | 450 38 6 | 0,1 | — | — |
| repaso | W2 | 138,3 | 478 38 15 | 0,1 | — | — |
| repaso | W2 | 259,3 | 471 38 27 | 0,1 | — | — |
| repaso | W2 | 106,5 | 478 38 15 | 0,1 | — | — |
| repaso | W1 | 99,5 | 450 38 6 | 0,1 | — | — |
| excavar | W1 | 78,8 | 464 38 1 | 9,1 | 86 | 0,11 |
| excavar | W2 | 138,4 | 478 38 15 | 25,7 | 336 | 0,08 |
| excavar | W1 | 188,5 | 454 38 17 | 10,5 | 143 | 0,07 |
| excavar | W1 | 118,0 | 450 38 6 | 23,6 | 340 | 0,07 |
| excavar | W2 | 214,9 | 473 38 21 | 8,9 | 130 | 0,07 |
| excavar | W2 | 3,7 | 477 43 1 | 22,0 | 336 | 0,07 |
| excavar | W2 | 184,0 | 474 38 15 | 15,7 | 246 | 0,06 |
| excavar | W2 | 179,5 | 471 38 17 | 1,2 | 19 | 0,06 |
| excavar | W2 | 59,1 | 473 38 15 | 12,1 | 194 | 0,06 |
| excavar | W1 | 56,4 | 456 38 14 | 11,4 | 184 | 0,06 |

## 2. Viaje aprovechable (`walk` sin `mina-*`)

| Estado | s por worker | muestras | % `reach: true` | s con alcance (estimado) |
|---|---|---|---|---|
| `objeto-final-camino` | 21,8 | 171 | 0,0 | 0,0 |
| `pared-camino` | 9,3 | 78 | 0,0 | 0,0 |
| `mueve-cofres` | 7,7 | 26 | 0,0 | 0,0 |
| `mueve-sector` | 7,7 | 25 | 84,0 | 6,4 |
| `mueve-deposito` | 6,8 | 42 | 0,0 | 0,0 |
| `repaso-camino` | 6,6 | 0 | — | — |
| `mueve-carril` | 6,0 | 51 | 76,5 | 4,6 |
| `mueve-vuelta` | 5,5 | 44 | 0,0 | 0,0 |
| `objeto-camino` | 5,1 | 36 | 80,6 | 4,1 |
| `pared-recoge` | 2,6 | 20 | 0,0 | 0,0 |
| `mueve-cuarto` | 2,5 | 0 | — | — |
| `objeto-final-espera` | 0,8 | 6 | 0,0 | 0,0 |
| `mueve-baja` | 0,1 | 1 | 100,0 | 0,1 |

### Parado con algo al alcance

| Estado | s parado por worker | muestras | % `reach: true` | s con alcance (estimado) |
|---|---|---|---|---|
| `objeto-espera` | 2,5 | 21 | 81,0 | 2,0 |
| `come` | 3,9 | 30 | 50,0 | 1,9 |
| `mueve-baja` | 1,2 | 10 | 100,0 | 1,2 |
| `mina-servidor` | 0,9 | 9 | 100,0 | 0,9 |
| `mueve-sector` | 0,3 | 1 | 100,0 | 0,3 |
| `mueve-vuelta` | 0,1 | 1 | 0,0 | 0,0 |
| `mueve-deposito` | 0,3 | 1 | 0,0 | 0,0 |
| `mueve-cofres` | 0,5 | 1 | 0,0 | 0,0 |
| `pared-busca` | 0,7 | 6 | 0,0 | 0,0 |
| `pared-camino` | 1,0 | 6 | 0,0 | 0,0 |
| `pared-parcha` | 1,7 | 14 | 0,0 | 0,0 |
| `pared-espera` | 0,8 | 7 | 0,0 | 0,0 |
| `depo-cofre` | 9,8 | 51 | 0,0 | 0,0 |
| `depo-mesa` | 3,7 | 20 | 0,0 | 0,0 |
| `depo-mochila` | 9,8 | 56 | 0,0 | 0,0 |
| `depo-comida` | 1,8 | 14 | 0,0 | 0,0 |
| `repaso-mira` | 0,6 | 1 | 0,0 | 0,0 |

## 3. Minado caminando y parado (s por worker)

| Estado | caminando | parado |
|---|---|---|
| `mina-piedra` | 101,0 | 18,6 |
| `mina-mineral` | 0,0 | 23,0 |
| `mina-servidor` | 0,0 | 0,9 |
| `mina-busca` | 0,0 | 0,1 |

## 4. Distancia recorrida (bloques por worker)

| Estado | bloques |
|---|---|
| `mina-piedra` | 375,4 |
| `objeto-final-camino` | 104,6 |
| `mueve-sector` | 41,0 |
| `mueve-cofres` | 37,7 |
| `pared-camino` | 36,9 |
| `repaso-camino` | 35,8 |
| `mueve-deposito` | 31,0 |
| `mueve-carril` | 24,5 |
| `objeto-camino` | 23,5 |
| `mueve-vuelta` | 23,2 |
| `mina-mineral` | 19,5 |
| `mueve-cuarto` | 13,7 |
| `pared-recoge` | 10,5 |
| `mueve-baja` | 4,8 |
| `objeto-final-espera` | 4,3 |
| `pared-mina` | 2,8 |
| `mina-servidor` | 1,4 |
| `repaso-mira` | 1,4 |
| `objeto-espera` | 1,1 |
| `pared-parcha` | 1,0 |
| `pared-busca` | 0,8 |
| `depo-cofre` | 0,4 |
| `depo-mesa` | 0,3 |
| `depo-mochila` | 0,3 |
| `mina-busca` | 0,3 |
| `come` | 0,1 |
| `depo-comida` | 0,1 |
| `espera-sector` | 0,1 |
| `depo-lava` | 0,1 |

## 5. Tramos más largos de un mismo estado

| Estado | Worker | inicio s | duración s | posición |
|---|---|---|---|---|
| `mueve-vuelta` | W2 | 129,4 | 8,9 | 448 38 -3 |
| `mueve-deposito` | W2 | 106,6 | 8,8 | 478 38 15 |
| `objeto-final-camino` | W2 | 98,8 | 7,6 | 477 38 2 |
| `objeto-final-camino` | W1 | 205,1 | 7,3 | 463 38 31 |
| `mina-piedra` | W2 | 199,9 | 7,0 | 470 38 31 |
| `objeto-final-camino` | W2 | 84,0 | 6,0 | 478 38 14 |
| `mina-piedra` | W1 | 128,1 | 5,9 | 449 38 18 |
| `depo-mochila` | W1 | 199,3 | 5,8 | 462 38 31 |
| `depo-mochila` | W1 | 242,6 | 5,8 | 463 38 -2 |
| `mina-piedra` | W2 | 7,5 | 5,7 | 466 38 1 |

## 6. Prioridades (todo lo que no es golpear un bloque)

Ritmo actual: 9,53 bloques/s por worker. La última columna es un cálculo, no una medición: cota máxima del ritmo si ese estado costara cero y lo demás no cambiara. Las cotas no se suman.

| Estado | s por worker | s/sector | cota bloques/s | cota de mejora % |
|---|---|---|---|---|
| `objeto-final-camino` | 21,8 | 10,9 | 10,37 | 8,8 |
| `pared-camino` | 10,3 | 5,2 | 9,91 | 4,0 |
| `depo-mochila` | 9,8 | 4,9 | 9,89 | 3,8 |
| `depo-cofre` | 9,8 | 4,9 | 9,89 | 3,7 |
| `mueve-cofres` | 8,3 | 4,1 | 9,83 | 3,2 |
| `mueve-sector` | 7,9 | 4,0 | 9,82 | 3,0 |
| `mueve-deposito` | 7,0 | 3,5 | 9,79 | 2,7 |
| `repaso-camino` | 6,6 | 3,3 | 9,77 | 2,5 |
| `mueve-carril` | 6,0 | 3,0 | 9,74 | 2,3 |
| `mueve-vuelta` | 5,6 | 2,8 | 9,73 | 2,1 |
| `objeto-camino` | 5,1 | 2,5 | 9,71 | 1,9 |
| `come` | 3,9 | 1,9 | 9,67 | 1,5 |
| `depo-mesa` | 3,7 | 1,9 | 9,66 | 1,4 |
| `pared-mina` | 2,7 | 1,4 | 9,63 | 1,0 |
| `pared-recoge` | 2,6 | 1,3 | 9,62 | 1,0 |
| `espera-sector` | 2,5 | 1,3 | 9,62 | 0,9 |
| `mueve-cuarto` | 2,5 | 1,3 | 9,62 | 0,9 |
| `objeto-espera` | 2,5 | 1,2 | 9,62 | 0,9 |
| `depo-comida` | 1,8 | 0,9 | 9,59 | 0,7 |
| `pared-parcha` | 1,7 | 0,9 | 9,59 | 0,6 |
| `mueve-baja` | 1,3 | 0,6 | 9,57 | 0,5 |
| `mina-servidor` | 0,9 | 0,4 | 9,56 | 0,3 |
| `objeto-final-espera` | 0,8 | 0,4 | 9,56 | 0,3 |
| `pared-espera` | 0,8 | 0,4 | 9,56 | 0,3 |
| `depo-lava` | 0,7 | 0,4 | 9,56 | 0,3 |
| `pared-busca` | 0,7 | 0,4 | 9,55 | 0,3 |
| `repaso-mira` | 0,6 | 0,3 | 9,55 | 0,2 |
| `mina-busca` | 0,1 | 0,0 | 9,53 | 0,0 |

## 7. Elecciones

Totales de todos los workers, no medias. La distancia es en línea recta desde los pies al centro del bloque: el más cercano así no siempre es el mejor (paredes, desniveles). Señala dónde mirar, no es un veredicto.

| Tipo | elecciones | % no al más cercano | bloques de más (media de esas) | caminado (media) | en recta (media) | llegó |
|---|---|---|---|---|---|---|
| `pared` | 39 | 10,3 | 1,2 | 14,5 | 2,7 | 24 |
| `parche` | 39 | 10,3 | 1,0 | 12,8 | 1,1 | 29 |
| `punto` | 26 | 0,0 | — | 7,4 | 3,7 | 17 |
| `objeto` | 951 | 9,5 | 1,3 | 0,6 | 0,6 | 754 |
| `cofre` | 13 | 23,1 | 11,5 | 9,8 | 9,4 | 13 |

«Caminado» y «en recta» van desde la elección hasta llegar al alcance del destino o, si no llega, hasta la siguiente elección del mismo tipo.

### Orden de cada tanda

Aproximado: el orden corto (vecino más próximo y 2-opt, en línea recta) conoce desde el inicio puntos que aparecieron a mitad de la tanda, ignora paredes y el orden real se suma de destino a destino, no por donde caminó.

| Tipo | tandas | puntos | orden real (bloques) | orden corto (bloques) | de más | % de más |
|---|---|---|---|---|---|---|
| `pared` | 4 | 39 | 171,0 | 151,7 | 19,3 | 12,7 |
| `parche` | 4 | 39 | 172,5 | 145,5 | 27,0 | 18,5 |
| `objeto` | 4 | 807 | 2.574,9 | 738,2 | 1.836,7 | 248,8 |

### Las 10 elecciones con más bloques de más

| Tipo | Worker | segundo | posición | elegido | más cercano | de más |
|---|---|---|---|---|---|---|
| `cofre` | W1 | 253,7 | 448 38 -2 | 463 38 -2 | 448 38 -3 | 14,0 |
| `objeto` | W1 | 160,5 | 457 38 18 | 455 38 31 | 457 38 16 | 12,3 |
| `cofre` | W1 | 239,4 | 448 38 1 | 463 38 -2 | 448 38 -3 | 10,5 |
| `objeto` | W1 | 159,7 | 455 38 18 | 455 38 31 | 454 38 16 | 10,5 |
| `cofre` | W1 | 258,0 | 463 38 -2 | 448 38 -3 | 458 38 -3 | 9,9 |
| `objeto` | W1 | 162,5 | 456 38 21 | 455 38 31 | 454 38 16 | 5,7 |
| `objeto` | W2 | 63,5 | 474 38 12 | 474 38 3 | 475 38 15 | 5,0 |
| `objeto` | W1 | 162,8 | 456 38 22 | 455 38 31 | 454 38 16 | 4,0 |
| `objeto` | W1 | 73,0 | 460 38 10 | 464 38 7 | 461 38 10 | 3,8 |
| `objeto` | W1 | 48,1 | 456 38 8 | 455 38 15 | 458 38 3 | 3,1 |
