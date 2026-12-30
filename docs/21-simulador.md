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

## Vetas por posición (opción A, elegida por el usuario)

Hoy Orey sortea en cada rotura, cerca de un 3 %, y la veta reemplaza bloques vecinos: dos corridas nunca son iguales. Aquí el azar sale de `semilla + coordenadas del bloque roto`:

- si da premio, qué mineral, de qué tamaño y en qué orden de vecinos crece;
- igual para cualquier worker y momento;
- si un vecino ya se picó, se salta: **la veta sale recortada**, como en el servidor. Por eso el mineral total puede cambiar con el orden de picado.

Descartado como banco principal: mineral puesto desde el inicio. Queda para aislar una pieza, como el orden de las paredes.

## Cómo se compara

Las heurísticas se comparan **sobre las mismas semillas**, mapa a mapa. No basta el tiempo total, porque el trabajo varía. De cada mapa se guarda:

| Dato | Detalle |
|---|---|
| Bloques | Cuántos y de qué tipo |
| Minerales | Cuántos y de qué tipo, incluidos los perdidos por veta recortada |
| **Posición de cada mineral** (pedido del usuario) | Coordenadas; interior, pared, esquina o suelo; altura; profundidad en la pared; distancia al worker al aparecer |
| Coste | Segundos por bloque, por mineral y por tipo de posición; camino recorrido; objetos perdidos |

Así se distingue si una heurística es mejor o si le tocó mineral más fácil. Se mira la media, la dispersión, los peores casos y en cuántos mapas gana cada una.

## Semillas

- Meta del usuario: cientos de miles, en paralelo por CPU. La velocidad real está **sin medir**.
- Conjuntos separados: uno para optimizar y otro, que no se toca, para confirmar.
- Los peores mapas se guardan como casos fijos de prueba.

## Cuándo se puede confiar en él

1. Con la heurística actual y las vetas grabadas, reproduce los tiempos reales con menos de un 10 % de diferencia, en total y por estado.
2. Las vetas por posición dan la misma cantidad por rotura, reparto por tipo y tamaño que las grabaciones con Orey.
3. La mejora prevista se confirma en el juego. Si no aparece, se corrige el modelo antes de seguir.

Muchas semillas reducen el azar, **no los errores del modelo**: si el simulador camina o recoge distinto que el juego, se equivoca igual en todas.

## Paridad completa (pedida por el usuario, 2026-12-29)

Meta de la jornada: que el simulador haga **todas** las actividades del worker con el mismo código del mod. Una actividad tiene paridad cuando corre en el simulador y su tiempo queda a menos de un 10 % del grabado.

| Actividad | Corre | Tiempo a menos del 10 % |
|---|---|---|
| Mover, saltar, chocar | [ ] | [ ] |
| Picar carriles y cambiar de carril | [ ] | [ ] |
| Recoger: al paso, a fin de carril y al final | [ ] | [ ] |
| Paredes: mineral, parche y revisión | [ ] | [ ] |
| Cambio de pico | [ ] | [ ] |
| Compactar | [ ] | [ ] |
| Comida y pociones | [ ] | [ ] |
| Depósito, cofres, mochilas y lava | [ ] | [ ] |
| Viajes (Baritone, aproximados) | [ ] | [ ] |
| Esperas y reparto con varios workers | [ ] | [ ] |
| Retirada y cuarto seguro | [ ] | [ ] |

Los mobs siguen fuera: la retirada se prueba provocándola. Lo que no aparezca en una grabación puede correr, pero no se da por calibrado.

## Orden

1. Grabación completa y una corrida que pase la comprobación.
2. Mover, recoger y picar, con un worker y lag fijo: recogida final, calibrada.
3. Paredes y carriles, con vetas por posición y muchas semillas.
4. Lag variable y rechazos.
5. Hambre, depósito y colas.
6. Varios workers y reparto.
7. La misma regla de vetas en el servidor de pruebas, en lugar del sorteo de Orey. La confirmación final sigue siendo con Orey.

Cada etapa se calibra con grabaciones antes de seguir. Lo ajustado con 2 workers no vale sin más para 8.
