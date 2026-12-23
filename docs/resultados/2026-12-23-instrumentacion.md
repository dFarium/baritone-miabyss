# Parte 3: instrumentación en 1.21.11 y 26.3

Fecha: 2026-12-23. Se repite con `npm run probe:selftest` desde `bench/`.

## Resultado experimental

Un cliente real mina en un servidor local con 245 ms de RTT. Las 18 comprobaciones pasan en ambas versiones.

| | 1.21.11 | 26.3 |
|---|---|---|
| Inicios de rotura, cliente / plugin | 166 / 166 | 164 / 164 |
| Bloques rotos según el plugin | 88 | 88 |
| Posiciones vacías, plugin / recuento del mundo | 74 / 74 | 74 / 74 |
| Confirmación, mediana | 274 ms | 272 ms |
| Desacuerdos de instaminado | 2 | 0 |

Hay menos posiciones vacías que roturas porque la prueba restaura filas mientras el cliente mina.

## Hallazgo: desacuerdo al aterrizar

Al caer tras un empujón, cliente y servidor pueden diferir un tick sobre si el jugador toca el suelo, y en el aire la velocidad se divide entre 5.

- Si se adelanta el cliente, da por roto un bloque que el servidor conserva, y el bloque reaparece.
- Si se adelanta el servidor, el cliente repite el clic sobre aire, sin consecuencias.

Consecuencia para el controlador (propuesta): no picar en el tick del aterrizaje. No se ha probado todavía.

## Cierre de 26.3 al arrancar

`ClientProductionRunTask` de Loom 1.20.2 no pasa las opciones de Java del manifiesto de Mojang; `runClient` sí incluye `StackShadowPages` y `enable-native-access`.

| Arranques de 26.3 | Cierres con 0xC0000005 |
|---|---|
| Sin las opciones | 14 de 22 |
| Con las opciones, jar final | 0 de 8 |
| `runClient` | 0 de 3 |

Los 22 incluyen arranques con y sin mods, con OpenGL y Vulkan, y con dos Java 25 distintos: todas las variantes fallaban.
Hipótesis: la opción decisiva es `-XX:StackShadowPages=32` (Java usa 8 por defecto). Las opciones se agregaron juntas y no se probaron por separado.
