# Corrida completa: simulador contra juego

> **Actualizado:** las diferencias de la primera tabla están explicadas en [De dónde venían las diferencias](#de-dónde-venían-las-diferencias). La comparación vigente es la de esa sección.

2 workers, 4 sectores de 16 × 16 × 5, configuración estándar con pan inicial. Juego: `14-13-57`, `14-22-04`, `14-36-36` (Baritone) y `14-43-55` (rutas propias). Simulador: semillas 1 a 192 con `sim.panInicial=32`, siempre con rutas propias.

## Resultado

- Terminan **190 de 192** semillas, en 39 s con 8 procesos.
- El trabajo total sale a un +4 % del juego, comparando medianas.
- **No hay paridad completa:** varias actividades pasan del 10 %. En casi todas, los valores reales caen dentro del rango entre semillas; con 4 corridas no se distingue el azar de un error.

Ticks sumados entre los dos workers. La diferencia es entre medianas; con cuatro corridas se toma la tercera.

| Estado | Juego, 4 corridas | Simulador: mín, mediana y máx | Dif. | Reales dentro del rango |
|---|---|---|---|---|
| Trabajo total, sin esperas | 13.229 / 11.784 / 11.234 / 11.636 | 11.317, 12.263, 15.892 | +4 % | 3 de 4 |
| `mina-piedra` | 4.810 / 4.819 / 4.850 / 4.792 | 4.760, 4.823, 4.896 | 0 % | 4 |
| `mina-mineral` | 840 / 820 / 712 / 787 | 578, 788, 924 | −4 % | 4 |
| `depo-mochila` | 1.381 / 1.248 / 1.324 / 1.254 | 1.138, 1.242, 1.393 | −6 % | 4 |
| `depo-cofre` | 372 / 592 / 349 / 615 | 266, 547, 606 | −8 % | 3 |
| `mueve-carril` | 499 / 371 / 272 / 660 | 143, 482, 1.533 | −3 % | 4 |
| `repaso-camino` | 274 / 251 / 243 / 254 | 224, 266, 658 | +5 % | 4 |
| `objeto-camino` | 423 / 482 / 225 / 442 | 133, 389, 1.122 | **−12 %** | 4 |
| `objeto-final-camino` | 560 / 757 / 706 / 548 | 408, 795, 4.064 | **+13 %** | 4 |
| `mueve-cuarto` | 1.556 / 267 / 354 / 252 | 235, 316, 527 | **−11 %** | 3 |
| `mueve-sector` | 347 / 235 / 353 / 193 | 157, 278, 539 | **−20 %** | 4 |
| `mueve-cofres` | 318 / 187 / 319 / 186 | 153, 231, 403 | **−27 %** | 4 |
| `pared-camino` | 444 / 454 / 352 / 362 | 308, 568, 866 | **+28 %** | 4 |
| `pared-recoge` | 153 / 133 / 155 / 137 | 102, 277, 543 | **+81 %** | 4 |
| `pared-parcha` | 96 / 83 / 65 / 64 | 66, 134, 216 | **+61 %** | 2 |
| `mina-servidor` | 45 / 79 / 34 / 22 | 14, 20, 25 | **−56 %** | 1 |
| `espera-sector` | 529 / 373 / 371 / 294 | 211, 309, 454 | **−17 %** | 3 |

También se apartan `depo-cola` (−53 %) y otros estados de menos de 130 ticks.

## Qué indica

- **Paredes: diferencia sistemática.** Las cuatro reales quedan muy por debajo de la mediana simulada en `pared-recoge`, `pared-camino` y `pared-parcha`. En la primera comparación el simulador también ponía más tapones (80 contra 38). Era del banco; causa abajo.
- **Rutas propias en el juego:** la corrida entera terminó sin atascos, a 23,12 bloques por segundo. Baritone dio 21,68, 22,69 y 24,08. Sigue por defecto Baritone.
- **`mueve-cuarto` de 1.556** en `14-13-57` no se repite. Sin explicar.

## De dónde venían las diferencias

Comparando los registros del juego y del simulador, evento por evento:

| Diferencia | Causa | De quién era | Arreglo |
|---|---|---|---|
| Paredes: 77 minerales por corrida simulada, 42 en el juego | Orey no pone mineral en casillas que ya marcó. Las marcas se guardan en el mundo y quedaban de corridas anteriores: 5.299 a 5.455 casillas, 313 de las 640 de la pared | Banco | `/bench start` borra las marcas |
| `pared-mina`: 267 ticks en el juego, 149 en el simulador, con los mismos 67 tramos de picado | La Eficiencia es un atributo que manda el servidor. Al volver de un bloque al pico tarda un viaje de red en llegar, y el mineral cuesta 4-6 ticks en vez de 1. De un pico a otro no se pierde (1.227 de 1.227 roturas) | Simulador: daba la Eficiencia al instante, y su servidor no se enteraba de los cambios de casilla de las paredes | [Regla](../22-reglas-del-juego.md) añadida: 249 ticks |
| Un worker perdió unos 1.200 ticks saltando contra un escalón (`15-04-37`) | El controlador soltaba las teclas en el aire y la ruta propia no terminaba el salto | Worker | La ruta sigue en el aire |
| Viajes | Con la misma ruta tardan los mismos ticks (149 y 149, 100 y 100, 57 y 57…). Cambia qué viajes tocan en cada corrida | Ninguno | — |

Los tiempos de pared medidos antes del 2026-12-30 se quedan cortos: en terreno sin tocar hay cerca del doble de mineral de pared.

### Comparación con el terreno limpio

Juego: `14-57-13`, `15-25-05` y `15-31-59`, con rutas propias. `15-04-37` se excluye por el salto fallido, ya arreglado. Simulador: 191 semillas. Medias de ticks sumados entre los dos workers. «Desvío»: cuántas veces el error esperable por azar con tres corridas; por debajo de 2 no se distingue del azar.

| Estado | Juego | Media | Simulador | Dif. | Desvío |
|---|---|---|---|---|---|
| **Trabajo total, sin esperas** | 13.067 / 12.411 / 11.666 | 12.381 | 12.491 | **+1 %** | 0,3 |
| `mina-piedra` | 4.745 / 4.795 / 4.844 | 4.795 | 4.831 | +1 % | 2,0 |
| `depo-mochila` | 1.219 / 1.238 / 1.250 | 1.236 | 1.247 | +1 % | 0,3 |
| `mina-mineral` | 931 / 822 / 706 | 820 | 782 | −5 % | 0,9 |
| `objeto-final-camino` | 677 / 928 / 435 | 680 | 799 | +17 % | 1,1 |
| `pared-camino` | 653 / 676 / 509 | 613 | 552 | −10 % | 1,2 |
| `mueve-carril` | 546 / 383 / 449 | 459 | 522 | +14 % | 0,6 |
| `depo-cofre` | 355 / 591 / 603 | 516 | 468 | −9 % | 0,7 |
| `objeto-camino` | 466 / 460 / 364 | 430 | 419 | −3 % | 0,1 |
| `mueve-cuarto` | 443 / 250 / 259 | 317 | 318 | 0 % | 0,0 |
| `repaso-camino` | 265 / 261 / 279 | 268 | 309 | +15 % | 0,7 |
| `pared-recoge` | 384 / 290 / 297 | 324 | 302 | −7 % | 0,5 |
| `mueve-sector` | 333 / 156 / 202 | 230 | 290 | +26 % | 1,6 |
| `pared-mina` | 306 / 257 / 238 | 267 | 249 | −7 % | 0,5 |

Ninguna actividad se aparta más de lo que explica el azar, pero tampoco se puede afirmar que todas estén a menos del 10 %: con tres corridas, varias siguen por encima. Hacen falta más corridas del juego.

**Rampa con rutas propias** (`15-15-38`, 1 worker, 10 de alto): válida, 5.150 roturas en 437 s, sin atascos. Es una corrida.

## Fallos pendientes

| Fallo | Dónde | Cuánto |
|---|---|---|
| «El servidor no acepta la piedra en 7 40 32» | Semilla 19 | 1 de 192 |
| «No se pudo dejar bien la pared en 11 42 -1»: ningún punto la ve | Semilla 95. Tras corregir la Eficiencia termina, pero el caso puede repetirse | 1 de 192 |
| «Cayó bajo el suelo de su pasada»: W8 cae por un hueco camino del depósito | 8 workers, semilla 8 (medido por el agente) | 1 de 8 |
| «El servidor cerró la conexión de ping» al arrancar el banco | Juego, segunda vez que pasa | 1 de 6 arranques de hoy |

Los tres primeros paran al worker. No se sabe aún si son del worker o del simulador.
