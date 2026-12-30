# Corrida completa: simulador contra juego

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

- **Paredes: diferencia sistemática.** Las cuatro reales quedan muy por debajo de la mediana simulada en `pared-recoge`, `pared-camino` y `pared-parcha`. En la primera comparación el simulador también ponía más tapones (80 contra 38). Causa sin averiguar; es lo siguiente.
- **Rutas propias en el juego:** la corrida entera terminó sin atascos, a 23,12 bloques por segundo. Baritone dio 21,68, 22,69 y 24,08. Sigue por defecto Baritone: faltan los atascos de la rampa.
- **`mueve-cuarto` de 1.556** en `14-13-57` no se repite. Sin explicar.

## Fallos pendientes

| Fallo | Dónde | Cuánto |
|---|---|---|
| «El servidor no acepta la piedra en 7 40 32» | Semilla 19 | 1 de 192 |
| «No se pudo dejar bien la pared en 11 42 -1»: ningún punto la ve | Semilla 95 | 1 de 192 |
| «Cayó bajo el suelo de su pasada»: W8 cae por un hueco camino del depósito | 8 workers, semilla 8 (medido por el agente) | 1 de 8 |
| «El servidor cerró la conexión de ping» al arrancar el banco | Juego, segunda vez que pasa | 1 de 6 arranques de hoy |

Los tres primeros paran al worker. No se sabe aún si son del worker o del simulador.
