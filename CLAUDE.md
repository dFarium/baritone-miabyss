# Distributed Mining Orchestrator

Excavar un área de 128 × 128 × 147 en Minecraft con varios workers automáticos y un orquestador. Versión objetivo: **26.3** (Java 25); el servidor real corre hoy 1.21.11.

**Al empezar o retomar:** leer «Ahora» en `TODO.md` y `docs/05-contexto-operativo.md`, que recoge lo que el usuario ya respondió. No volver a preguntárselo.

## Límites que no se cruzan

- Solo servidores locales o expresamente autorizados. Mine in Abyss prohíbe Baritone en su servidor público, salvo el permiso puntual del staff que confirmó el usuario (`docs/05`), y dentro de sus límites. La tarea real será en unos meses; hasta entonces todo es local y `bench-client` conserva su bloqueo a 127.0.0.1. El servidor de destino y el área se configurarán desde el dashboard en ese momento.
- Ningún worker envía más paquetes que un jugador normal, y como máximo una rotura por tick.
- `mining-probe` nunca debe actuar, enviar paquetes ni mostrar lo que detecta: en el servidor real el usuario juega a mano.
- `docs/00-prompt-inicial.md` es la especificación original y la referencia de alcance: no se modifica. Si una decisión se aparta de ella, avisar y documentar el motivo.

## Forma de trabajo

- Responder y documentar en español.
- Trabajar por partes, en el orden del plan. No adelantar funcionalidades de partes posteriores.
- Probar cada función por separado y en el área más pequeña que cubra el problema. Las pruebas de punta a punta y el piso real de 128 × 128 van al final, con la solución completa.
- Distinguir siempre hechos confirmados, cálculos, hipótesis y resultados experimentales.
- **Avisar primero de lo que no se hizo.** Si algo que pidió el usuario no se hace, o se hace distinto, va en la primera línea de la respuesta, con el motivo comprobado.

### Guardar al momento
El chat se compacta y lo que solo está ahí se pierde.
- Cada medición, decisión del usuario y pendiente se escribe en el repositorio, con commit, **antes** de presentarlo: mediciones en `docs/resultados/`, decisiones en `docs/05` o en el diseño que toque, pendientes en `TODO.md`.
- `bench/runs/` y las carpetas temporales no van al repositorio: de ahí se copia el resumen.
- `TODO.md` se actualiza sobre la marcha, no solo al cerrar tareas. Su sección «Ahora» va arriba: tareas por prioridad, pasos intermedios si hacen falta, estado y siguiente paso.

### Mediciones
- Comparar antes y después con la misma configuración, número de workers y velocidad del juego. Anotar el commit medido y cuántas corridas son; con una sola, decirlo.
- Revisar cada corrida alrededor de un minuto después de lanzarla: que haya arrancado y avance.
- Paralelo por defecto: programar y compilar en un worktree aparte mientras corre una medición, y lanzar otra corrida con otro `--ports` si alcanza la memoria. Si puede alterar los tiempos, decirlo. No editar ni compilar en la carpeta desde la que se está midiendo.

### Reparto del trabajo
Para gastar menos tokens (pedido del usuario):
- **La sesión principal supervisa.** Decide el diseño, escribe el encargo, revisa el diff y los datos, habla con el usuario, lanza las corridas largas y hace los commits.
- **El agente `implementador` (Sonnet) ejecuta** las tareas acotadas. El encargo lleva objetivo, archivos, decisiones ya tomadas y criterio de terminado.
- Se hace directamente lo que cueste menos que explicarlo.
- Para corregir un trabajo, se continúa el mismo agente. Uno a la vez, salvo tareas independientes. Si falla dos veces en lo mismo, lo resuelve la sesión principal.

## Dónde está cada cosa

| Carpeta | Contenido |
|---|---|
| `bench/` | Banco de pruebas en TypeScript sobre Node 24. `npm run check`, `npm test`, `npm run perfil` (tiempos por estado) |
| `bench-client/` | Mod con los controladores, incluido el propio |
| `bench-probe/` | Plugin de Paper que registra roturas y MSPT (`/bench start <nombre>`, `/bench stop`) |
| `mining-probe/` | Mod pasivo para la instancia del usuario. Compila para 1.21.11 y 26.3 (`-Pmc=26.3`) |
| `orchestrator/` | .NET 10 con PostgreSQL. Pruebas desde ahí: `dotnet test --solution Orchestrator.slnx` |
| `dashboard/` | Vue 3, servido por el orquestador. `npm run recorrido` |

| En `docs/` | Tema |
|---|---|
| `01`, `02` | Análisis inicial y diseño del benchmark |
| `03`, `04`, `06` | Controlador propio, fases siguientes y decisión aprobada (ADR) |
| `07`, `18` | Base del worker; arranque desde un juego normal y límites del mapa |
| `08`, `09` | Depósito; maldición al subir |
| `10`, `12`, `13` | Orquestador, conexión del mod y dashboard |
| `11` | Paredes: mineral y parchado |
| `14`, `15`, `17` | Picos y compactado; pociones y comida; mochilas |
| `16` | Seguridad: mobs, retirada, cuarto seguro y muerte |
| `19` | Traza: estados del worker en cada tick |
| `resultados/` | Mediciones y sesiones analizadas |
