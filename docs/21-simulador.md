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
| Picar carriles y cambiar de carril | [x] | [ ] |
| Recoger: al paso, a fin de carril y al final | [x] | [ ] |
| Paredes: mineral, parche y revisión | [x] | [ ] |
| Inventario: espacio, montones y botar lo que sobra | [ ] | [ ] |
| Mochilas: guardar y vaciar, con las reglas del plugin | [ ] | [ ] |
| Cambio de pico | [ ] | [ ] |
| Compactar | [ ] | [ ] |
| Comida y pociones | [ ] | [ ] |
| Depósito: cofres, cuotas y lava | [ ] | [ ] |
| Viajes (Baritone, aproximados) | [ ] | [ ] |
| Esperas y reparto con varios workers | [ ] | [ ] |
| Retirada y cuarto seguro | [ ] | [ ] |
| Rampa y bajada de piso | [ ] | [ ] |

**Mochilas (pedido del usuario):** las pone un plugin del servidor, así que el simulador reproduce sus reglas ([docs/17](17-mochilas.md)): la ventana de 27 casillas se abre un tick después del clic y tarda además el lag; el contenido se guarda un tick después de cada clic y al cerrar; dos mochilas iguales se bloquean si alguna está abierta; lo que no entró sigue en el inventario y se reintenta. Sirve para ver por qué hoy no ahorran viajes.

Los mobs siguen fuera: la retirada se prueba provocándola. Lo que no aparezca en una grabación puede correr, pero no se da por calibrado.

## Primer sector real contra simulado (2026-12-30)

El código de carriles, recogida y paredes del worker corre sobre el juego simulado (`Game`, `SimGame`). Escenario: el primer sector de W1 y W2 de la corrida `2026-12-30-02-29-15`, con el mundo, el inventario y las vetas grabadas. Se repite con `./gradlew simSector -Pcorrida=<carpeta> [-Pworker=W1]`.

Estado: bloques y minerales salen exactos y picar cumple (menos del 10 %). El total cumple en W2 y **no en W1**. No cumplen mover entre carriles ni recoger, así que en la tabla de paridad estas actividades solo se marcan en «Corre».

### Sector W1 (ticks 75–1900, ida y vuelta 5)

| medida | real | simulado | diferencia |
|---|---|---|---|
| ticks | 1826 | 2183 | +19.6 % |
| bloques | 1281 | 1281 | +0.0 % |
| minerales | 73 | 73 | +0.0 % |
| `mina-piedra` * | 1227 | 1222 | -0.4 % |
| `objeto-camino` * | 160 | 374 | +133.8 % |
| `mina-mineral` * | 144 | 144 | +0.0 % |
| `objeto-final-camino` * | 96 | 125 | +30.2 % |
| `pared-camino` | 66 | 46 | -30.3 % |
| `mueve-carril` * | 59 | 189 | +220.3 % |
| `objeto-final-espera` | 28 | 32 | +14.3 % |
| `mueve-baja` | 25 | 25 | +0.0 % |
| `mina-servidor` | 5 | 5 | +0.0 % |
| `objeto-espera` | 5 | 7 | +40.0 % |
| `mina-busca` | 3 | 6 | +100.0 % |
| `repaso-mira` | 3 | 3 | +0.0 % |
| `pared-mina` | 2 | 2 | +0.0 % |
| `pared-parcha` | 2 | 2 | +0.0 % |
| `pared-busca` | 1 | 1 | +0.0 % |

`*`: pesa más de un 5 % del total. Del simulado: {devueltos=15, minerales=73, puestos=1, recogidos=1281, rotos=1281, veta saltada=8}.

Primera divergencia: bloque golpeado en t=118 (real mina-piedra|[448,40,0] [450.451, 38.0, 1.3], simulado mina-mineral|- [450.467, 38.000, 1.300]); posición (> 0,05) en t=130 (real mina-mineral|[450,38,0] [450.361, 38.0, 1.3], simulado mina-piedra|[451,38,0] [450.300, 38.000, 1.220]); estado en t=117 (real mina-piedra|[450,39,0] [450.467, 38.0, 1.3], simulado mina-mineral|[450,39,0] [450.467, 38.000, 1.300]); 

20 semillas: ticks mínimo 1628, mediana 2042, máximo 3488; 38913 ticks/s en un hilo (20273 contando montar cada escenario).

### Sector W2 (ticks 118–1963, ida y vuelta 5, sin los 43 ticks de viaje hasta el sector)

| medida | real | simulado | diferencia |
|---|---|---|---|
| ticks | 1846 | 1818 | -1.5 % |
| bloques | 1289 | 1289 | +0.0 % |
| minerales | 122 | 122 | +0.0 % |
| `mina-piedra` * | 1188 | 1174 | -1.2 % |
| `mina-mineral` * | 233 | 226 | -3.0 % |
| `objeto-final-camino` | 80 | 52 | -35.0 % |
| `pared-camino` | 69 | 75 | +8.7 % |
| `mueve-carril` * | 62 | 94 | +51.6 % |
| `objeto-camino` | 44 | 49 | +11.4 % |
| `objeto-espera` | 29 | 11 | -62.1 % |
| `objeto-final-espera` | 27 | 25 | -7.4 % |
| `mueve-baja` | 26 | 25 | -3.8 % |
| `pared-recoge` | 19 | 27 | +42.1 % |
| `pared-espera` | 18 | 19 | +5.6 % |
| `pared-mina` | 18 | 18 | +0.0 % |
| `mina-servidor` | 15 | 6 | -60.0 % |
| `pared-parcha` | 12 | 12 | +0.0 % |
| `pared-busca` | 3 | 3 | +0.0 % |
| `repaso-mira` | 2 | 2 | +0.0 % |
| `mina-busca` | 1 | 0 | -100.0 % |

`*`: pesa más de un 5 % del total. Del simulado: {devueltos=16, minerales=122, puestos=9, recogidos=1289, rotos=1289, veta saltada=1}.

Primera divergencia: bloque golpeado en t=125 (real mueve-baja|- [466.396, 42.0, 1.477], simulado mina-piedra|[466,41,1] [466.392, 41.922, 1.504]); posición (> 0,05) en t=118 (real mueve-baja|- [466.507, 43.0, 1.504], simulado mueve-baja|- [466.605, 43.000, 1.504]); estado en t=125 (real mueve-baja|- [466.396, 42.0, 1.477], simulado mina-piedra|[466,41,1] [466.392, 41.922, 1.504]); 

20 semillas: ticks mínimo 1787, mediana 1868, máximo 2049; 44124 ticks/s en un hilo (20670 contando montar cada escenario).

Qué separa a W1 (medido salvo donde se dice):
- La primera divergencia es de un tick: el aviso de un mineral llega al simulador antes que en la grabación. La ida y vuelta real varía entre 4 y 6 ticks y el simulador la usa fija en 5; la veta se reconstruye (ver docs/22).
- El sobrante está en `objeto-camino`: tres episodios de unos 90 a 130 ticks en los que el worker camina contra un mineral sin picar para llegar a un objeto del otro lado, hasta agotar el tope de recogida. La grabación real tiene uno igual (103 ticks, t 1433). Es comportamiento del worker, no del motor; no se corrigió.
- El resultado de W1 depende mucho del azar de la suelta: entre 20 semillas el total va de 1628 a 3488 ticks (W2, de 1787 a 2049). Una sola corrida real no basta para validar ese estado.

Velocidad medida: 36.000 a 44.000 ticks/s en un hilo dentro del bucle (18.000 a 20.000 contando montar cada escenario), bajo la meta de 60.000. Muestreo corto (24 muestras, solo orientativo): choques de bloques 25 %, objetos y sus fusiones 30 %, `Miner.picks` 8 %.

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
