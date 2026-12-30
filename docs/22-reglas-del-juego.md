# 22. Reglas del juego que reproduce el simulador

Motor de física de la primera mitad de la etapa 2 de `21`: `bench-client/src/main/java/dev/benchclient/sim`, Java sin Minecraft, sin reloj y sin azar. Las reglas salen de leer el 26.3 descompilado (no se copia código) y se contrastan con una grabación real.

Estado: **grabada** = contrastada con la corrida; **leída** = solo del código.

## Movimiento (`Player`)

| Regla | Fórmula | De dónde | Estado |
|---|---|---|---|
| Teclas | adelante/atrás e izquierda/derecha valen ±1 o 0; vector normalizado, ×0,98 y estirado al cuadrado: `min(|v|·√(1+t²), 1)`, con `t` = menor/mayor componente | `KeyboardInput.tick`, `LocalPlayer.modifyInput` | grabada |
| Empezar a correr | adelante, comida > 6, y tecla de correr o segundo toque de adelante antes de 7 ticks | `LocalPlayer.aiStep` | grabada (doble toque) |
| Dejar de correr | sin adelante, comida ≤ 6 o choque que no sea de roce (< 0,1396 rad) | `shouldStopRunSprinting`, `isHorizontalCollisionMinor` | leída (choque) |
| Eco de correr | el servidor devuelve el estado mandado y el cliente lo aplica `ida y vuelta + 1` ticks después (`SprintEcho`) | observado; sincronización de la entidad | grabada |
| Aceleración | en suelo 0,1 (×1,3 corriendo); en aire 0,02 (0,026 corriendo); vale el correr del mismo tick | `travelInAir`, `Player.getSpeed` | grabada |
| Giro | `vx += x·cos − z·sin`, `vz += z·cos + x·sin`, con la tabla de 65.536 senos | `Entity.moveRelative`, `Mth` | grabada |
| Al final del tick | `vy = (vy − 0,08)·0,98`; `vx, vz *= 0,6·0,91` en suelo, `0,91` en aire | `LivingEntity.travelInAir` | grabada |
| Parada | `vx² + vz² < 9·10⁻⁶` → 0; `|vy| < 0,003` → 0 | `LivingEntity.aiStep` | grabada |
| Salto | `vy = 0,42`; corriendo, +0,2 hacia el giro; 10 ticks entre saltos | `jumpFromGround` | leída (no hay saltos) |
| Colisiones | primero Y, después el eje horizontal de mayor movimiento; caja 0,6 × 1,8 | `Entity.collide` | grabada |
| Escalón | hasta 0,6 si está en suelo y choca en horizontal | `Entity.collide` | leída |
| Salir de un bloque | metido en un cubo, velocidad ±0,1 hacia el hueco más cercano | `moveTowardsClosestSpace` | leída |

## Formas (`Shapes`)

Aire y fluidos sin colisión; cubo para piedra, adoquín, minerales y mesa; cofre 14 × 14 × 14 píxeles (la mitad de uno doble llega al borde de la otra); puerta, hoja de 3 píxeles. Un estado sin forma no choca y se cuenta (`BlockWorld.unsupported`); en W1 y W2, ninguno.

## Minado (`Mining`)

| Regla | Fórmula | De dónde | Estado |
|---|---|---|---|
| Avance por tick | `velocidad / dureza / 30` (100 si la herramienta no sirve) | `BlockBehaviour.getDestroyProgress` | grabada |
| Velocidad | pico de netherita 9; si > 1, `+ eficiencia² + 1`; `×(1 + 0,2·Haste)`; en el aire `/5` | `Player.getDestroySpeed` | grabada (suelo); aire leída |
| Eficiencia | atributo del jugador: el servidor la cambia en su tick al ver otro objeto en la mano y el cliente se entera un viaje después. Hasta entonces, tras un bloque, el pico pica sin ella | `LivingEntity`, cambio de equipo | grabada |
| Casilla | el cliente avisa al final del tick si cambió, y antes de usar un objeto | `ensureHasSentCarriedItem` | grabada |
| Durezas | piedra 1,5; adoquín 2; cofre y mesa 2,5; minerales y puerta 3 | registro de bloques | grabada piedra, hierro, carbón |
| Romper | avance ≥ 1 al empezar: en el acto; si no, se suma cada tick hasta 1 | `MultiPlayerGameMode` | grabada |
| Espera | 5 ticks tras un bloque de varios ticks, salvo que se suelte (el worker lo hace) | `continueDestroyBlock` | ver fallos |
| Límite | una rotura por tick | regla del proyecto | grabada |

## Objetos (`Item`, `Items`), reglas del servidor

| Regla | Fórmula | De dónde | Estado |
|---|---|---|---|
| Caída | `vy −= 0,04`; choque; `×0,98` (en suelo, horizontal `×0,6` más); en suelo y bajando, `vy *= −0,5` | `ItemEntity.tick` | grabada |
| Quieto | posado y lento, solo se mueve si `(ticks + id) % 4 == 0` | `ItemEntity.tick` | grabada |
| Recogida | espera de 10 ticks y caja del jugador ensanchada (1; 0,5; 1) | `Player.aiStep` | grabada |
| Fusión | cada 2 ticks si cambió de casilla, si no cada 40; alcance 0,5 horizontal; se vacía el montón menor | `ItemEntity.mergeWithNeighbours` | grabada (parcial) |
| Caducidad | 6.000 ticks | `ItemEntity.tick` | leída |

Orden dentro del tick: lo roto entre ticks empieza a caer en el siguiente. Si la grabación apunta el `b` en el mismo tick que el `o+` (57 de unos 5.000), el objeto ya da un paso ese tick (inferido de las muestras, no leído).

## Qué se toma de la grabación

`pos`, `vel`, `suelo`, `choque` y `sprint` son del final del tick; `teclas` y `yaw`, los usados en él. Así, el estado de `t−1` más las teclas y el giro de `t` dan `pos` de `t`. Antes de simular `t` se aplican las líneas `region` y `b` con tick ≤ `t`. El controlador actúa antes de moverse: al picar en `t` vale el suelo del final de `t−1`.

`pos` y `vel` tienen 3 decimales. **Cálculo** del error inevitable a 1 tick: hasta 0,0015 por eje (0,0005 de posición inicial, de velocidad y de la comparada), 0,0021 en horizontal; en valor típico (raíz cuadrática media) 0,0007 en horizontal y nada en vertical sobre suelo.

## Validación

```
cd bench-client
./gradlew simValida -PbaritoneJar=<jar> -Pcorrida=<carpeta> [-Pworker=W1] [-Pfallos=20]
```

**Medido** en `2026-12-30-02-29-15-…/orq-x2-r1`. Se depuró con W1; W2 se corrió al final, sin cambios posteriores en las reglas. Distancias en bloques.

### Movimiento

Ida y vuelta medida en las confirmaciones: 5 ticks. Fuera: interfaz abierta (485 ticks en W1, 651 en W2) y el primer tick. No hubo fluidos ni saltos de más de 1 bloque.

| medida | W1: n | media | p95 | máx | W2: n | media | p95 | máx |
|---|---|---|---|---|---|---|---|---|
| 1 tick (meta p95 ≤ 0,01) | 5641 | 0,0005 | 0,0012 | 0,031 | 5525 | 0,0011 | 0,0012 | 0,742 |
| 20 ticks libres (meta p95 ≤ 0,1) | 271 | 0,005 | 0,002 | 0,378 | 262 | 0,015 | 0,069 | 0,953 |
| 100 ticks libres | 51 | 0,024 | 0,146 | 0,383 | 48 | 0,071 | 0,439 | 0,976 |
| 1 tick, Baritone al mando | 769 | 0,199 | 0,255 | 0,256 | 675 | 0,170 | 0,255 | 0,256 |
| 1 tick, bloques aún sin grabar | 74 | 0,078 | 0,078 | 0,078 | 118 | 0,126 | 0,211 | 0,211 |

Las tres primeras filas no incluyen las dos últimas. Fallos:

- **Baritone**: en 708 de 708 ticks andando de W1 el rumbo difiere más de 10° del giro grabado. Gira para moverse y restaura el giro antes de grabar: con estos datos no se puede reproducir. Haría falta grabar el giro usado al moverse.
- **Bloques sin grabar**: la primera `region` del worker llega en el tick 73. Antes el motor no ve suelo; las ventanas de 20 y 100 ticks que empiezan ahí se separan hasta 14 y 221 bloques y van aparte.
- **0,029–0,031** (9 ticks en W1; casi todos los de W2): la diferencia entre andar y correr. Hipótesis: el eco tarda 4 o 6 ticks en vez de 5 (en W1, 176 confirmaciones tardaron 4).
- **Hasta 0,74** (W2, ticks 983, 1278–1285): el jugador cambia de sitio de golpe sin teclas y queda con velocidad cero. Compatible con una corrección del servidor; no se excluyen por ser de menos de 1 bloque.
- Empujón entre jugadores: cada tick que sus cajas se tocan, `0,05 · min(1/√d, 1) / √d` por la separación en cada eje, con `d` la mayor de las dos (`Entity.push`, leída). La fuerza (1,0 veces la fórmula, una vez por tick) y el retraso con que se ve al otro (7 ticks) se midieron en cinco grabaciones con dos workers en el cuarto. Sin ella, el último trayecto al cuarto con otro dentro tardaba 42 ticks en vez de 70-177.

### Minado

| | roturas | exactas | ±1 | fuera | exactas o ±1 (meta ≥ 95 %) |
|---|---|---|---|---|---|
| W1 | 2599 | 2598 | 0 | 1 | 99,96 % |
| W2 | 2644 | 2636 | 0 | 8 | 99,70 % |

W2 tiene además 7 roturas abandonadas a medias, sin comparar. Los 9 fallos son minerales que tardan de 1 a 5 ticks de más, todos tras un `usar_en` (parchado) posterior a la rotura anterior. Encaja con la espera de 5 ticks sin soltar (cada comparación parte de cero), pero no se ha encontrado en el código del worker por qué no la soltó.

### Objetos (contra el servidor)

| medida | n | media | p95 | máx | > 0,01 |
|---|---|---|---|---|---|
| posición en cada muestra | 32101 | 0,020 | 0,007 | 4,80 | 525 (1,6 %) |
| última muestra posado | 2208 | 0,036 | 0,009 | 4,80 | 68 (3,1 %) |

| tick de recogida | objetos | exactos | ±1 | más | nunca alcanzados |
|---|---|---|---|---|---|
| W1 | 1446 | 1394 | 28 | 17 | 7 |
| W2 | 1581 | 1515 | 30 | 16 | 20 |

Cada objeto parte de la posición y velocidad de su `o+`. Se separan 96 de 5.043: 26 sin bloque de origen, centrados en la casilla (parecen grava caída, cuya velocidad posterior no es la del `o+`), y 70 rotos por un jugador, sin causa comprobada. De las fusiones, 1.920 salen iguales, 53 no se reproducen y 20 salen con otro montón o al revés. Los fallos de recogida no se han analizado.

### Velocidad

| un hilo | ticks/s |
|---|---|
| solo jugador | 6,3 millones |
| jugador y 50 objetos | 535.000 |

Sobra frente a la meta deseable de `21` (60.000), pero falta el controlador, que es el encargo siguiente.

## Cliente, servidor y vetas (`SimGame`)

- Cliente y servidor tienen cada uno su mundo. Lo que sube tarda 2 ticks y lo que baja 4 (ida y vuelta 5).
- Una casilla que el cliente cambió por su cuenta no acepta avisos del servidor hasta que llega la confirmación de su última acción; ahí se queda con lo que el servidor tenga (si era mineral, vuelve).
- Metido en un bloque recién puesto, el objeto sale por el lado libre más cercano.
- Botines: tablas del juego, con Toque de seda y Fortuna y azar por semilla y posición.
- Vetas grabadas: el barrido del servidor las anota con atraso. La rotura que abrió cada una se deduce de lo que vio el worker. Y nadie puede romper como piedra una casilla que llegó a ser mineral: si el servidor recibe el golpe antes, el mineral aparece entonces.
- Sin modelar en `SimGame` (fallan con «no simulado»): rutas, contenedores, comer, mobs, muerte. Los otros workers no se ven.

## No se modela

Hambre, lava y agua (solo se sabe que no chocan), vetas, varios workers que se ven entre sí, lag variable, agacharse, usar objetos, escaleras, bloques que caen, mobs, empujones, objetos metidos en un bloque, inventario lleno al recoger.
