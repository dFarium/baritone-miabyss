# Corrida completa: simulador contra juego

> **Actualizado:** las diferencias de la primera tabla están explicadas en [De dónde venían las diferencias](#de-dónde-venían-las-diferencias). La comparación vigente es la de [Paridad con 14 partidas](#paridad-con-14-partidas).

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

## Paridad con 14 partidas

Juego: 14 partidas del 2026-12-30 con terreno limpio y rutas propias, 2 workers y 4 sectores (`14-57-13` y de `15-25-05` a `17-23-07`). Las cinco últimas, con la versión final del worker. Simulador: 192 semillas. Medias de ticks sumados entre los dos workers.

| Actividad | Juego | Simulador | Dif. |
|---|---|---|---|
| **Trabajo total, sin esperas** | 12.517 | 12.481 | **0 %** |
| `mina-piedra` | 4.801 | 4.832 | +1 % |
| `mina-mineral` | 831 | 781 | −6 % |
| `mueve-carril` | 474 | 517 | +9 % |
| `objeto-camino` | 389 | 419 | +8 % |
| `objeto-final-camino` | 752 | 792 | +5 % |
| `objeto-espera` | 138 | 149 | +8 % |
| `objeto-final-espera` | 51 | 47 | −9 % |
| `repaso-camino` | 295 | 307 | +4 % |
| `pared-camino` | 586 | 553 | −6 % |
| `pared-recoge` | 321 | 301 | −6 % |
| `pared-mina` | 275 | 248 | −10 % |
| `pared-parcha` | 140 | 134 | −4 % |
| `pared-espera` | 47 | 43 | −9 % |
| `depo-mochila` | 1.282 | 1.245 | −3 % |
| `depo-cofre` | 466 | 469 | +1 % |
| `depo-mesa` | 185 | 174 | −6 % |
| `mueve-sector` | 293 | 287 | −2 % |
| `mueve-cofres` | 277 | 258 | −7 % |
| `mueve-cuarto` | 346 | 319 | −8 % |
| `mueve-deposito` | 67 | 65 | −3 % |
| `espera-sector` | 363 | 370 | +2 % |

`mina-piedra`, `depo-mochila`, `mina-mineral` y `mina-servidor` difieren más de lo que explica el azar (más de 2 veces el error esperable); las tres primeras, dentro del 10 %. Algunas cifras del simulador son de antes de añadir el arranque medido (`sim.arranque`), que solo cambia las esperas.

**Lo que no llega al 10 %:**

| Estado | Juego | Simulador | Qué es |
|---|---|---|---|
| `mina-servidor` | 25 ticks | 20 | Ticks sueltos esperando una confirmación. Hipótesis: el ping real varía y el simulado es fijo. 5 ticks de 12.500 |
| `mina-busca` | 9 ticks | 10 | 1 tick |
| `depo-lava` | 89 ticks | 78 | Ocurre en el 57 % de las corridas en los dos; cuando ocurre, 156 y 157 ticks. Coincide |
| `depo-cola` | 5 de 14 partidas, 180 ticks | 49 %, 153 ticks | Con 5 casos no se distingue del azar |
| `mueve-vuelta` | 3 de 14 partidas, 65 ticks | 44 %, 87 ticks | Con 3 casos no se distingue del azar |
| `espera-cuarto` | 738 ticks | 901 | No es trabajo: el que acaba primero espera al otro |

## Paradas del worker encontradas y arregladas

Salieron al simular miles de semillas con 2 y 8 workers. Todas detenían al worker o lo dejaban sin terminar.

| Parada | Arreglo |
|---|---|
| Quería tapar un hueco de la pared con su propio cuerpo dentro (semilla 19) | Se aparta antes |
| Un hueco sin apoyo se daba por imposible para siempre (95, 7070, 7087, 7587) | Se vuelve a probar al tapar el de al lado |
| Sin camino al depósito en ese momento (25 de 147 semillas con 8 workers) | Espera y reintenta, hasta 60 veces |
| Hueco en el suelo que un vecino iba a tapar (518) | Espera hasta 400 ticks |
| Caía en uno de esos huecos (4056; antes, la 8 con 8 workers) | Sale de un salto |
| Otro worker encima del hueco que hay que tapar (175) | Espera a que se quite |
| El primero en llegar al cuarto seguro tapaba el paso al segundo (14 y otras 4) | Cada uno toma el sitio libre más lejos de la puerta |
| Paraba a comer en la puerta y luego empujaba la hoja cerrada (20078, 27032) | Con algo en medio, pide ruta, que abre la puerta |
| Cuatro puntos de mira fallidos por centímetros (37011) | Segunda vuelta desde donde esté |

Después de todos los arreglos: **564 de 564** semillas nuevas terminan (370 con 2 workers y 194 con 8), y otras 446 en el ensayo de un minuto. En el juego, 7 partidas sin paradas, incluidas una con 8 workers (`16-53-46`, 38,1 b/s) y la rampa (`16-59-35`, válida).

## Pendiente

- **Empujar contra mineral del sector vecino:** 100 ticks perdidos cada vez. En un 12 % de las semillas con 2 workers y en 1 de las 9 primeras partidas; con 8 workers, 7 veces en una partida.
- **Repasos que obligan a excavar otra vez:** en 2 de las 5 últimas partidas (`17-15-40`, `17-23-07`). Sin investigar.
- La partida sigue saliendo «DESCARTADA» porque la cuota de adoquín no cuenta las mochilas.
- «El servidor cerró la conexión de ping» al arrancar el banco: no se repitió.

## Ensayo de la hora de simulación

10 procesos durante un minuto, contando el arranque: 446 corridas, ningún fallo, 0,46 MB de resultados. **Cálculo** para una hora: unas 40.000 corridas y unos 40 MB. No se ha lanzado.
