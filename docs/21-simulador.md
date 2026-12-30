# Simulador: optimizar sin abrir Minecraft

Acordado con el usuario el 2026-12-29. Diseño; sin programar. Se apoya en la [grabación completa](20-grabacion.md).

## Para qué

Comparar heurísticas (orden de objetos, paredes, carriles, reparto) sobre muchos mapas, solo con la CPU, y llevar al juego únicamente la mejor.

## Cómo es (aprobado por el usuario, 2026-12-29)

**Simula el mundo, no al worker.** El código que decide es el mismo del mod, detrás de una interfaz «qué veo / qué hago» con dos implementaciones: Minecraft y el simulador. En Java. Hoy solo una parte está separada (`core/`): carriles, recogida y depósito aún usan clases del juego, y separarlos por piezas es el trabajo más grande.

**Tick a tick, sin reloj real.** Cada tick representa 50 ms, pero se calcula el siguiente en cuanto acaba el anterior. Nada del código compartido puede mirar el reloj del PC ni dormir: solo cuenta ticks. Misma semilla y mismo código, mismo resultado exacto.

| Regla | Cómo | Precisión esperada |
|---|---|---|
| Movimiento | Fórmulas del juego: aceleración, roce, correr, choques | Alta |
| Minado | Dureza, pico, Eficiencia, Haste, una rotura por tick | Alta |
| Objetos | Caída, espera de 10 ticks, alcance, fusión | Media: rebotan al azar |
| Lag | Lo enviado y lo recibido llegan tarde, con el RTT grabado | Alta en lo normal, media en picos |
| Rechazos | Con la frecuencia grabada | Media |
| Hambre y pociones | Gasto por rotura y distancia, tiempo de uso | Alta |
| Depósito, lava y colas | Tiempo medido de cada paso, un worker por sitio | Media |
| Varios workers | En el mismo mundo, por turnos dentro del tick | Alta |
| Viajes con Baritone | Ruta corta a la velocidad medida | Media |
| Mobs | Fuera al principio | — |

Una regla solo entra si puede cambiar qué heurística gana.

### Metas de velocidad (cálculo, sin medir)

Una corrida de 5 minutos son 6.000 ticks.

| Meta | Ticks/s por hilo | 100.000 mapas en 16 hilos |
|---|---|---|
| 5 s por corrida (pedido del usuario) | 1.200 | 8,7 h |
| 0,5 s | 12.000 | 52 min |
| 0,1 s | 60.000 | 10 min |

La primera es el mínimo; la tercera hace cómodas las tandas grandes. Con varios workers cuesta más. Si no alcanza, antes de simplificar reglas se mide qué gasta (se espera que sean los rayos y las búsquedas de bloques). Saltar tramos sin decisiones queda como último recurso y se valida contra el tick a tick.

## Vetas por posición

**Corregido el 2026-12-30.** El usuario eligió la opción A (la veta sale recortada si faltan vecinos) porque se creía que el servidor hacía eso. No es así: comprobado en el código de Orey y en la grabación. Se sigue lo que hace el servidor; la forma recortada queda como opción (`vetas.crecimiento=FIXED_SHAPE`).

Orey sortea en cada rotura de piedra natural. El simulador saca ese azar de `semilla + coordenadas del bloque roto`, igual para cualquier worker y momento.

| Premio | Por rotura | Tamaño | Qué hace |
|---|---|---|---|
| Hierro | 1,5 % | 1 a 4 | Crece por la piedra vecina al tick siguiente |
| Carbón | 1 % | 3 a 10 | Igual |
| Grava | 0,5 % | 3 a 12 | No se coloca: caen sus objetos |

- La casilla que ya no es piedra se salta sin contarla y la veta sigue por otra: solo queda corta si no hay por dónde crecer.
- Por eso el orden de picado cambia **dónde** sale el mineral y casi nada **cuánto**.
- Con cualquier premio, la piedra rota no suelta nada.

Medido: 622.338 roturas de 135 corridas dan 1,504 % de hierro, 0,991 % de carbón y 0,510 % de grava. Repitiendo la grabación con 2.000 semillas salen 303 de carbón y 175 de hierro; lo grabado fue 294 y 178. Con la forma recortada saldría casi la mitad (159 y 90). Sin explicar: las vetas de 3 de hierro salen algo más de lo esperado.

Descartado como banco principal: mineral puesto desde el inicio. Queda para aislar una pieza, como el orden de las paredes.

## Cómo se compara

Las heurísticas se comparan **sobre las mismas semillas**, mapa a mapa. No basta el tiempo total, porque el trabajo varía. De cada mapa se guarda:

| Dato | Detalle |
|---|---|
| Bloques | Cuántos y de qué tipo |
| Minerales | Cuántos y de qué tipo |
| **Posición de cada mineral** (pedido del usuario) | Coordenadas; interior, pared, esquina o suelo; altura; profundidad en la pared; distancia al worker al aparecer |
| Coste | Segundos por bloque, por mineral y por tipo de posición; camino recorrido; objetos perdidos |

Así se distingue si una heurística es mejor o si le tocó mineral más fácil. Se mira la media, la dispersión, los peores casos y en cuántos mapas gana cada una.

## Semillas

- Meta del usuario: cientos de miles, en paralelo por CPU. La velocidad real está **sin medir**.
- Conjuntos separados: uno para optimizar y otro, que no se toca, para confirmar.
- Los peores mapas se guardan como casos fijos de prueba.

## Parámetros sin recompilar (pedido por el usuario, 2026-12-30)

Todo valor que decide el comportamiento del worker se cambia desde un archivo, sin recompilar, para poder probar muchas variantes de una actividad.

| Tipo | Ejemplos | ¿Se cambia? |
|---|---|---|
| Ajuste del worker | Distancias, esperas, topes, pesos y criterio de cada heurística | Sí, con nombre, valor por defecto y rango válido |
| Escenario | Lag, encantamientos, Haste, tamaño del sector, cantidad de workers | Sí |
| Regla del juego | Gravedad, dureza, alcance | No: cambiarla da resultados falsos |
| Límite del proyecto | Una rotura por tick, paquetes de un jugador normal | No |

- Los valores por defecto son los actuales: sin archivo, el worker se comporta igual.
- El mismo archivo sirve en el simulador y en el juego. Un nombre desconocido o fuera de rango es un error, no se ignora.
- Cada resultado guarda todos los valores usados.
- Se puede barrer uno o varios parámetros y pedir qué se maximiza (bloques por segundo, mineral por minuto) o minimiza (tiempo de recogida, objetos perdidos), siempre sobre las mismas semillas y confirmando con el conjunto reservado.

**Punto de partida de la minería (medido):** un worker solo picando carriles llegó a 19,07 bloques/s, un 95 % del máximo de 20 (una rotura por tick). En la última comparación, 2 workers hicieron 21,5 entre ambos, cerca de la mitad del máximo cada uno. La mayor parte de lo que falta está en lo que se hace sin picar.

## Primera tanda grande (pedida por el usuario, 2026-12-30)

Solo cuando la paridad esté completa y comprobada, y si la velocidad lo permite.

- **Duración:** 1 hora como máximo, en paralelo, dejando CPU libre para usar el PC.
- **Tamaño:** 1 GB como máximo en total, comprimido. El programa lleva la cuenta y para al llegar.
- **Antes:** una prueba de 1 minuto para medir mapas por segundo y bytes por mapa, y con eso fijar cuántos mapas entran.
- **De cada mapa:** semilla, configuración, versión del código, tiempo total y por estado, bloques, objetos perdidos, y cada mineral con su posición y su coste.
- **Tick a tick:** solo los peores mapas y una muestra pequeña al azar. Cualquier otro se repite desde su semilla.
- **Reparto:** la mayoría para optimizar; un conjunto aparte, que no se mira, para confirmar.
- El dataset no va al repositorio: solo el resumen y cómo rehacerlo.

## Cuándo se puede confiar en él

1. Con la heurística actual y las vetas grabadas, reproduce los tiempos reales con menos de un 10 % de diferencia, en total y por estado.
2. Las vetas por posición dan la misma cantidad por rotura, reparto por tipo y tamaño que las grabaciones con Orey.
3. La mejora prevista se confirma en el juego. Si no aparece, se corrige el modelo antes de seguir.

Muchas semillas reducen el azar, **no los errores del modelo**: si el simulador camina o recoge distinto que el juego, se equivoca igual en todas.

## Paridad completa (pedida por el usuario, 2026-12-29)

Meta de la jornada: que el simulador haga **todas** las actividades del worker con el mismo código del mod. Una actividad tiene paridad cuando corre en el simulador y su tiempo queda a menos de un 10 % del grabado.

| Actividad | Corre | Tiempo a menos del 10 % |
|---|---|---|
| Mover, saltar, chocar | [x] | [x] salvo saltos, sin datos ([docs/22](22-reglas-del-juego.md)) |
| Picar carriles y cambiar de carril | [x] | [x] `mina-piedra` +1 %, `mina-mineral` −8 %, `mueve-carril` −10 % (rango entre semillas muy ancho) |
| Recoger: al paso, a fin de carril y al final | [x] | [ ] `objeto-camino` −56 % |
| Paredes: mineral, parche y revisión | [x] | [ ] `pared-camino` +47 %, `pared-recoge` +173 % |
| Inventario: espacio, montones y botar lo que sobra | [x] | [x] `depo-lava` igual |
| Mochilas: guardar y vaciar, con las reglas del plugin | [x] | [x] `depo-mochila` −8 % |
| Cambio de pico | [x] `sim.recambio` | [ ] sin grabación con que comparar |
| Compactar | [x] | [x] `depo-mesa` −1 % |
| Comida y pociones | [x] | [x] comida igual; pociones (`sim.pociones`) sin grabación |
| Depósito: cofres, cuotas y lava | [x] | [x] cofres y trayectos −4 a −5 %; `depo-cola` −16 % |
| Viajes (caminos propios, no Baritone) | [x] | [ ] `mueve-sector` −18 %; viaje a viaje sí ([abajo](#primer-sector-real-contra-simulado-2026-12-30)) |
| Esperas y reparto con varios workers | [x] | [ ] `espera-sector` −32 %, `espera-cuarto` +40 % |
| Retirada y cuarto seguro | [x] el cuarto; sin mobs no hay retirada por amenaza | [ ] `mueve-cuarto` −8 %; la retirada sin medir |
| Rampa y bajada de piso | [ ] | [ ] |

**Mochilas (pedido del usuario):** las pone un plugin del servidor, así que el simulador reproduce sus reglas ([docs/17](17-mochilas.md)): la ventana de 27 casillas se abre un tick después del clic y tarda además el lag; el contenido se guarda un tick después de cada clic y al cerrar; dos mochilas iguales se bloquean si alguna está abierta; lo que no entró sigue en el inventario y se reintenta. Sirve para ver por qué hoy no ahorran viajes.

Los mobs siguen fuera: la retirada se prueba provocándola. Lo que no aparezca en una grabación puede correr, pero no se da por calibrado.

## Primer sector real contra simulado (2026-12-30)

El código de carriles, recogida y paredes del worker corre sobre el juego simulado (`Game`, `SimGame`). Escenario: el primer sector de W1 y W2 de la corrida `2026-12-30-02-29-15`, con el mundo, el inventario y las vetas grabadas. Se repite con `./gradlew simSector -Pcorrida=<carpeta> [-Pworker=W1]`.

Estado tras arreglar las tablas de botín (abajo): bloques y minerales salen exactos, el total cumple en los dos (W1 +3,4 %, antes +19,6 %; W2 −2,4 %) y picar también. No cumplen mover entre carriles en W1 ni recoger.

### Sector W1 (ticks 75–1900, 1826 de trabajo, ida y vuelta 5)

| medida | real | simulado | diferencia |
|---|---|---|---|
| ticks | 1826 | 1888 | +3.4 % |
| bloques | 1281 | 1281 | +0.0 % |
| minerales | 73 | 73 | +0.0 % |
| `mina-piedra` * | 1227 | 1220 | -0.6 % |
| `objeto-camino` * | 160 | 165 | +3.1 % |
| `mina-mineral` * | 144 | 144 | +0.0 % |
| `objeto-final-camino` * | 96 | 70 | -27.1 % |
| `pared-camino` | 66 | 71 | +7.6 % |
| `mueve-carril` * | 59 | 129 | +118.6 % |
| `objeto-final-espera` | 28 | 23 | -17.9 % |
| `mueve-baja` | 25 | 25 | +0.0 % |
| `mina-servidor` | 5 | 5 | +0.0 % |
| `objeto-espera` | 5 | 26 | +420.0 % |
| `mina-busca` | 3 | 3 | +0.0 % |
| `repaso-mira` | 3 | 2 | -33.3 % |
| `pared-mina` | 2 | 2 | +0.0 % |
| `pared-parcha` | 2 | 2 | +0.0 % |
| `pared-busca` | 1 | 1 | +0.0 % |

`*`: pesa más de un 5 % del total. Del simulado: {devueltos=13, minerales=73, puestos=1, recogidos=1385, rotos=1281, veta saltada=8}.

Primera divergencia: bloque golpeado en t=118 (real mina-piedra|[448,40,0] [450.451, 38.0, 1.3], simulado mina-mineral|- [450.467, 38.000, 1.300]); posición (> 0,05) en t=130 (real mina-mineral|[450,38,0] [450.361, 38.0, 1.3], simulado mina-piedra|[451,38,0] [450.300, 38.000, 1.220]); estado en t=117 (real mina-piedra|[450,39,0] [450.467, 38.0, 1.3], simulado mina-mineral|[450,39,0] [450.467, 38.000, 1.300]);

20 semillas: ticks mínimo 1635, mediana 1863, máximo 1938.

### Sector W2 (ticks 118–1963, 1846 de trabajo, ida y vuelta 5, sin los 43 ticks de viaje hasta el sector)

| medida | real | simulado | diferencia |
|---|---|---|---|
| ticks | 1846 | 1801 | -2.4 % |
| bloques | 1289 | 1289 | +0.0 % |
| minerales | 122 | 122 | +0.0 % |
| `mina-piedra` * | 1188 | 1173 | -1.3 % |
| `mina-mineral` * | 233 | 226 | -3.0 % |
| `objeto-final-camino` * | 80 | 94 | +17.5 % |
| `pared-camino` | 69 | 90 | +30.4 % |
| `mueve-carril` | 62 | 68 | +9.7 % |
| `objeto-camino` | 44 | 26 | -40.9 % |
| `objeto-espera` | 29 | 23 | -20.7 % |
| `objeto-final-espera` | 27 | 9 | -66.7 % |
| `mueve-baja` | 26 | 25 | -3.8 % |
| `pared-recoge` | 19 | 8 | -57.9 % |
| `pared-espera` | 18 | 18 | +0.0 % |
| `pared-mina` | 18 | 18 | +0.0 % |
| `mina-servidor` | 15 | 5 | -66.7 % |
| `pared-parcha` | 12 | 12 | +0.0 % |
| `pared-busca` | 3 | 3 | +0.0 % |
| `repaso-mira` | 2 | 2 | +0.0 % |
| `mina-busca` | 1 | 1 | +0.0 % |

`*`: pesa más de un 5 % del total. Del simulado: {devueltos=15, minerales=122, puestos=9, recogidos=1449, rotos=1289, veta saltada=3}.

Primera divergencia: bloque golpeado en t=125 (real mueve-baja|- [466.396, 42.0, 1.477], simulado mina-piedra|[466,41,1] [466.392, 41.922, 1.504]); posición (> 0,05) en t=118 (real mueve-baja|- [466.507, 43.0, 1.504], simulado mueve-baja|- [466.605, 43.000, 1.504]); estado en t=125 (real mueve-baja|- [466.396, 42.0, 1.477], simulado mina-piedra|[466,41,1] [466.392, 41.922, 1.504]);

20 semillas: ticks mínimo 1749, mediana 1876, máximo 2173.

- El exceso que tenía W1 (`objeto-camino`, episodios contra un mineral sin picar) desapareció al soltar el mineral lo que suelta en el juego.
- El total depende del azar de la suelta: una sola corrida real no basta para validar un estado.

## Corrida completa: N workers con el ciclo entero (2026-12-30)

`FullSim` corre el `OrchestratedController` de cada worker sobre un mundo común, con reparto en memoria, depósito, lava, mochilas, comida, pociones, picos, cuarto seguro y los caminos propios. Sin sustitutos y sin mobs (el monitor de amenazas sí corre). Por defecto equivale a la corrida estándar `2026-12-30-02-29-15`: 2 workers, 2×2 sectores, 3 cofres por tipo, paredes, 2 picos, cuotas 1500 y 1500, compactado, cuarto seguro, 640 panes, 4 mochilas, sin pan inicial, ida y vuelta 5.

```
./gradlew simCompleta -Psemillas=24 [-Pdesde=1] [-Psim.workers=8 -Psim.sectoresX=4 -Psim.sectoresZ=4]
```

| Claves | Qué cambian |
|---|---|
| `sim.workers`, `sim.sectoresX`, `sim.sectoresZ`, `sim.alto`, `sim.activos` | Tamaño de la corrida |
| `sim.deposito` (0: sin nicho), `sim.cuota`, `sim.cuotaCobble` (0: sin lava), `sim.compactar`, `sim.seguro`, `sim.paredes`, `sim.cuenca` | El sitio |
| `sim.arranque` | Ticks hasta que se abre el proyecto; 72, medido en el juego |
| `sim.picos`, `sim.eficiencia`, `sim.recambio`, `sim.mochilas`, `sim.haste`, `sim.pociones`, `sim.comida` (−1: saciado), `sim.comidaInicial`, `sim.panInicial`, `sim.casilla` | El equipo. El banco de hoy da 32 panes al empezar: `sim.panInicial=32` |
| `sim.idaVueltaTicks`, `sim.bloquesPorSegundo`, `sim.orqRetrasoMs`, `sim.quietoTicks`, `sim.topeTicks`, `orq.*`, `vetas.*` | Red, ritmo, final y reparto |
| `worker.*` | Parámetros del worker (`simParametros` los lista) |

La corrida acaba cuando el área está verificada y todos llevan 220 ticks seguidos esperando (así entregan lo que queda y se refugian).

### Paridad: 24 semillas contra W1+W2 de la corrida real

**Comparación más reciente, con 190 semillas y cuatro corridas reales:** [resultado](resultados/2026-12-30-corrida-completa-simulada.md). La de abajo usa una sola corrida.

Ticks por estado sumados entre los dos workers. **!** marca más de un 10 % en la mediana.

| medida | real | mediana | mín | máx | diferencia |
|---|---|---|---|---|---|
| ticks de la corrida | 6970 | 6825 | 6193 | 7631 | -2 % |
| ticks hasta verificar el área | 6234 | 5804 | 5095 | 6724 | -7 % |
| viajes al depósito | 4 | 4 | 4 | 5 | 0 % |
| guardados en mochilas | 3 | 3 | 2 | 5 | 0 % |
| comidas | 4 | 4 | 4 | 4 | 0 % |
| bloques rotos | 5158 | 5200 | 5155 | 5224 | +1 % |
| bloques puestos | 38 | 80 | 34 | 104 | +109 % **!** |
| piedra quemada | 64 | 57 | 0 | 304 | -12 % **!** |
| objetos perdidos | 0 | 1 | 0 | 7 | - |
| `mina-piedra` | 4784 | 4825 | 4769 | 4905 | +1 % |
| `objeto-camino` | 1015 | 444 | 291 | 951 | -56 % **!** |
| `objeto-final-camino` | 947 | 782 | 503 | 1345 | -17 % **!** |
| `mina-mineral` | 848 | 777 | 622 | 904 | -8 % |
| `depo-cofre` | 634 | 608 | 579 | 673 | -4 % |
| `espera-cuarto` | 593 | 833 | 472 | 1273 | +40 % **!** |
| `depo-mochila` | 554 | 508 | 449 | 642 | -8 % |
| `mueve-carril` | 519 | 469 | 201 | 1220 | -10 % |
| `espera-sector` | 449 | 307 | 210 | 410 | -32 % **!** |
| `mueve-cofres` | 441 | 420 | 278 | 564 | -5 % |
| `pared-camino` | 407 | 598 | 362 | 763 | +47 % **!** |
| `mueve-sector` | 361 | 296 | 189 | 460 | -18 % **!** |
| `mueve-cuarto` | 340 | 314 | 251 | 395 | -8 % |
| `mueve-deposito` | 322 | 307 | 249 | 376 | -5 % |
| `repaso-camino` | 248 | 261 | 238 | 692 | +5 % |
| `depo-mesa` | 197 | 196 | 196 | 196 | -1 % |
| `mueve-vuelta` | 189 | 216 | 139 | 435 | +14 % **!** |
| `depo-cola` | 161 | 135 | 0 | 309 | -16 % **!** |
| `come` | 156 | 156 | 156 | 156 | 0 % |
| `objeto-espera` | 126 | 146 | 65 | 290 | +15 % **!** |
| `pared-mina` | 117 | 160 | 70 | 208 | +37 % **!** |
| `pared-recoge` | 117 | 319 | 88 | 531 | +173 % **!** |
| `depo-comida` | 70 | 70 | 70 | 70 | 0 % |
| `objeto-final-espera` | 68 | 38 | 22 | 55 | -44 % **!** |
| `pared-parcha` | 64 | 138 | 64 | 186 | +116 % **!** |
| `mueve-baja` | 51 | 51 | 51 | 51 | 0 % |
| `pared-espera` | 37 | 44 | 4 | 94 | +18 % **!** |
| `mina-servidor` | 30 | 19 | 14 | 23 | -37 % **!** |
| `depo-lava` | 29 | 29 | 0 | 70 | 0 % |
| `repaso-mira` | 27 | 25 | 24 | 54 | -7 % |
| `pared-busca` | 26 | 62 | 29 | 82 | +137 % **!** |
| `mina-busca` | 13 | 9 | 4 | 26 | -31 % **!** |
| `otro` | 0 | 0 | 0 | 1 | - |

- Fuera del rango de las 24 semillas quedan `objeto-camino`, `espera-sector`, `mina-servidor` y `objeto-final-espera`; el resto de las diferencias cae dentro de lo que ya varía entre semillas.
- No se investigaron ni se ajustó nada para que cuadraran.
- El final no se compara bien: la grabación real se cortó con un criterio distinto, y empieza con 72 ticks sin configuración que el simulador no tiene (ya restados en «ticks hasta verificar»).
- Objetos perdidos: 0 en la real; en el simulador, mediana 1 y máximo 7 (casi todo carbón).

### Coste

| Workers | ticks/s (proceso ya caliente) | MB asignados por mapa | Memoria viva de un mapa (muestreada) |
|---|---|---|---|
| 1 | 26.000 a 31.000 | unos 550 | sin medir |
| 2 | 13.000 a 17.000 | 480 a 700 | unos 3 MB |
| 8 (16 sectores) | unos 4.100 | 4.400 a 6.000 | unos 44 MB |

El primer mapa de cada proceso cuesta unos 6 s. Las cifras de memoria viva salen de muestrear el montón tras recoger basura cada 50 ms: orientativas.

### Fallos encontrados al montarlo

| Fallo | De quién | Arreglo |
|---|---|---|
| «No se pudo dejar bien la pared» en las semillas 5, 9 y 18 (fila de arriba del sector) | Simulador: encima de las paredes había aire. En el juego el área va al fondo de una cuenca, y sin el bloque de arriba no hay cara donde apoyar el tapón. Con `sim.cuenca=0` se repite | Cuenca de 20 |
| Nunca salía cobblestone ni mineral crudo; el mineral caía como bloque y se quemaba toda la piedra sobrante de la cuota | Simulador: `Loot` leía el formato antiguo de las tablas de botín | Formato de 26.3 |
| 8 de 24 semillas no acababan: el worker empujaba la puerta del cuarto para siempre | Worker (caminos propios): con los ojos dentro de la casilla de la puerta no encontraba cara a la que apuntar | Apunta a la hoja |
| 8 workers, semilla 5: casilla del suelo dada por inalcanzable | Worker: en las paredes iba en línea recta contra un bloque | La línea recta mira también el paso |

**Abierto:** con 8 workers, la semilla 8 para en el tick 2758 («Cayó bajo el suelo de su pasada»): W8 iba al depósito y cayó en un hueco del suelo del área en 25 39 0. Pasa igual sin los arreglos de pared; sin investigar. Con 8 workers se probaron las semillas 1 a 8 y es la única que falla.

## Qué existe ya (revisado el 2026-12-29)

No encontré ninguno que cubra picar, objetos, inventario y cofres a la velocidad que buscamos. Revisión por búsqueda web y sus README; nada se instaló ni se probó.

| Proyecto | Qué da | Por qué no basta |
|---|---|---|
| [MineSim](https://github.com/HelixYT2/MineSim) (Rust, MIT) | Movimiento y choques exactos, unos 8 M ticks/s (cifras suyas) | Es de 1.21.11. Su README no lista picar, objetos ni inventario. Un proyecto muy nuevo, sin adopción visible |
| [prismarine-physics](https://github.com/PrismarineJS/prismarine-physics) (JavaScript, MIT) | Física del jugador | Su README solo describe movimiento. Otro lenguaje; soporte de 26.3 sin confirmar |
| [CraftGround](https://github.com/yhs0602/minecraft-simulator-benchmark) y MineRL | El juego real, controlado por programa | De 57 a 280 pasos/s en sus mediciones; el mínimo nuestro es 1.200 |
| [Minestom](https://github.com/Minestom/Minestom) (Java, Apache) y [Pumpkin](https://github.com/Pumpkin-MC/Pumpkin) (Rust, GPL) | Servidores rehechos | Son servidores: el movimiento lo calcula el cliente, que seguiría faltando |
| [Grim](https://github.com/MWHunter/Grim) (Java, GPL) | Predice el movimiento del jugador | Va dentro de un anticheat; habría que extraerlo, y solo cubre movimiento |

**Decisión:** seguir con el propio. De MineSim se toma el método: repetir una partida grabada y exigir la misma posición. Es lo que ya hace la validación de la física.

**Alternativa si la extracción del código del worker se atasca:** el juego real sin ventana y sin esperar al reloj. Daría las reglas exactas sin reescribirlas, pero mucho más lento. Velocidad con nuestro worker: sin medir.

## Orden

1. Grabación completa y una corrida que pase la comprobación.
2. Mover, recoger y picar, con un worker y lag fijo: recogida final, calibrada.
3. Paredes y carriles, con vetas por posición y muchas semillas.
4. Lag variable y rechazos.
5. Hambre, depósito y colas.
6. Varios workers y reparto.
7. La misma regla de vetas en el servidor de pruebas, en lugar del sorteo de Orey. La confirmación final sigue siendo con Orey.

Cada etapa se calibra con grabaciones antes de seguir. Lo ajustado con 2 workers no vale sin más para 8.
