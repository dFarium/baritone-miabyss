# Conexión del mod con el orquestador

Fecha: 2026-12-24. Diseño; sin programar. Une la parte 6 (worker) con la 7 ([docs/10](10-orquestador.md)).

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

**Con el juego**, cuando el PC esté libre: un worker en 2 sectores, después 4 workers en 2 × 2 y dos pisos, y por último un worker que se cierra a mitad.
