# Conexión del mod con el orquestador

Fecha: 2026-12-24. Programado y probado, también dentro de Minecraft. Une la parte 6 (worker) con la 7 ([docs/10](10-orquestador.md)).

## Un sector tiene que ser alcanzable

Al excavar un sector, el worker queda en un pozo de 5 de hondo. No puede subir sin rampa, así que **solo puede pasar a un sector pegado a lo que ya está despejado a su nivel**. Reparto del orquestador:

- Quien aún está arriba, sin haber bajado a este piso, puede tomar cualquier sector libre.
- Quien ya bajó solo recibe el suyo, si lo dejó a medias, o uno que toque por un lado a un sector ya excavado y conectado con el suyo.
- Si no hay ninguno, espera. No se bloquea para siempre: cuando los vecinos terminan, las zonas se unen.

## Piezas en el mod

| Pieza | Qué hace | ¿Usa Minecraft? |
|---|---|---|
| `Link` | WebSocket, latidos, reintentos, reconexión y parada propia a los 7 s | No |
| `Outbox` | Mensajes sin confirmar, en disco: sobreviven al cierre del juego | No |
| `AssignedWork` | Sector asignado, generación, órdenes y configuración vigentes | No |
| `MineTask` | Excava el sector asignado en vez de una lista fija | Sí |

- El hilo de la conexión nunca toca el juego: deja lo recibido en una cola que se lee en cada tick.
- WebSocket del propio Java, sin dependencias nuevas.
- **La conexión manda sobre la excavación:** sin asignación vigente no se rompe nada. Al detenerse, el worker suelta en un punto seguro y lo confirma con `WorkerStopped`.
- Los 7 s se cuentan con el reloj monótono desde que se **envió** el último mensaje confirmado.
- El token va en un archivo fuera del repositorio, indicado por una propiedad de Java.
- `bench-client` conserva su bloqueo a 127.0.0.1, tanto para Minecraft como para el orquestador.

## Qué cambia en la excavación

- El plan pasa de una lista de sectores a uno solo, con entrada por arriba o desde un sector vecino ya despejado.
- Hay dos tareas: excavar y repasar. El repaso solo mira y recoge; si encuentra bloques, informa y el sector se reasigna.
- El cierre de piso que hacía el benchmark lo hace el orquestador. El modo anterior se conserva para comparar.

## Cómo se prueba

**Sin el juego**, contra el orquestador real y una excavación simulada: recorrido completo, conexión cortada, orquestador reiniciado, mensaje repetido, cierre del proceso con mensajes sin confirmar, orden de pausa y cambio de configuración.

## Qué quedó hecho

- `dev.benchclient.core` (sin Minecraft): `Link`, `Outbox`, `AssignedWork` y `Pace` (tope `maxBlocksPerSecond`, al empezar cada bloque). `Worker` suelta en seco con `halt`.
- `OrchestratedController`: controlador `orquestado` del mensaje `run`. Además de `haste`, `id`, `output` y `seconds` lleva `server` (`127.0.0.1:puerto`), `tokenFile` y `state` (archivo de pendientes, uno por worker); `box` no hace falta, y conviene `resume: true` para no exigir piedra bajo los pies. El token va en un archivo y su ruta llega en este mensaje, no en una propiedad de Java.
- Soltar por plazo, rechazo, orden de detener o bienvenida distinta: se deja de picar en ese mismo tick y `WorkerStopped` sale cuando el jugador está parado. Lo soltado no se retoma aunque vuelva la conexión.
- `DepositMade` con lo que falta en el inventario tras cada entrega.
- Entrada a un sector: por arriba, por su pozo; estando abajo, desde el vecino despejado más cercano de los cuatro.

**Límites conocidos:** entrar desde arriba solo sirve desde justo encima del piso abierto; del borde de la cuenca, 20 bloques más arriba, no se puede bajar. Sin paredes, lava ni pociones.

**Probado en el juego** (2026-12-24, [resultados](resultados/2026-12-24-orquestado.md)): entrada por arriba y por un vecino en X y en Z, repaso, 4 workers con paso de piso, juego cerrado a mitad y orquestador reiniciado.

**Sin probar en el juego:** el tope de cadencia; `blocksCleared` contra el mundo.

**Con el juego:** un worker en 2 sectores, después 4 workers en 2 × 2 y dos pisos, y por último un worker que se cierra a mitad. La primera corrida debe confirmar la entrada por arriba y por un vecino en X y en Z, y el repaso; la segunda, el paso de piso; la tercera, que `Outbox` entrega al volver.

**Depósito con varios cofres (probado el 2026-12-24, [resultados](resultados/2026-12-24-deposito-equipo.md)):** el controlador toma de `storage` todos los cofres de `stone` y `valuables`, envía un `DepositMade` por cofre, informa `WAITING_FOR_OPERATOR` con todos llenos (el orquestador lo convierte en aviso solo al cambiar) y, al entrar en un sector ya bajado, prefiere el lado al que se llega andando. Detalle y pruebas en [docs/08](08-deposito.md).

## La rampa (sin probar en el juego)

- `TaskAssigned` con `ramp: true` (piso −1) no crea carriles sino `RampTask`, con los puntos de `config.ramp`. Informa y entrega como un sector; en el repaso, `clean` es «todo despejado y con apoyo».
- **Entrada viniendo de abajo o de fuera** (depósito, final de la rampa): una sola inundación desde el jugador y, por orden, lado del sector alcanzable, boca del pozo alcanzable y, si no se sabe, el lado más cercano. Desde arriba no cambia nada.
- `onFoot` vale a cualquier altura (`Flood` en 3D), con la inundación reutilizada hasta 3 s y limitada a la zona de trabajo (proyecto, rampa, cofres y jugador, más 8).

## Cómo se lanzan las corridas

El área está al fondo de una cuenca con 20 bloques de pared a ras de sus bordes, como en el pozo real (pedido del usuario, 2026-12-24).

Desde `bench/`. Cada una levanta un PostgreSQL temporal, el orquestador compilado, el servidor y los juegos, y lo cierra todo al terminar.

```powershell
npm run bench:orq -- --workers=1 --sectores=2x1
npm run bench:orq -- --workers=4 --sectores=2x2 --alto=7
npm run bench:orq -- --workers=1 --sectores=2x1 --prueba=corte
```

`--prueba=orquestador` lo reinicia a mitad. `--ensayo` no abre Minecraft y usa `SimMain` como cliente: prueba el montaje, no la excavación. La corrida se juzga con `bench-probe` y la base del orquestador (`bench/src/orchestrated.ts`); una rotura vale si su worker tenía asignado ese sector para excavar entre 100 ms antes y 500 ms después.

**Entrar desde arriba** a un sector que ya tiene hueco (probado el 2026-12-24): si en la casilla de entrada queda piedra y se llega andando por encima del piso, se abre el pozo, o se sigue si está a medio abrir; si no, `Travel` se deja caer hasta la entrada a ras de piso o, si no se puede pisar, hasta el lado más cercano. La caída permitida es el alto del sector (`maxFallHeightNoWater` de Baritone; 5 bloques cuestan 1 corazón) y solo en ese viaje. Si no hay dónde, la corrida falla con el sector y la posición.

`--prueba=relevo` (con `--workers=2`) lo ejercita: W2 espera arriba sin trabajo, se corta W1 a mitad de su primer sector, W2 recibe ese sector cuando queda libre y luego W1 vuelve; W2 debe terminarlo. `2x1` solo prueba la entrada por un vecino en X; para Z, `--sectores=1x2`.
