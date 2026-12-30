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

### Reparto del trabajo
Para gastar menos tokens (pedido del usuario):
- **La sesión principal supervisa.** Decide el diseño, escribe el encargo, revisa el diff y los datos, habla con el usuario, lanza las corridas largas y hace los commits.
- **El agente `implementador` (Sonnet) ejecuta** las tareas acotadas. El encargo lleva objetivo, archivos, decisiones ya tomadas y criterio de terminado.
- Se hace directamente lo que cueste menos que explicarlo.
- Para corregir un trabajo, se continúa el mismo agente. Uno a la vez, salvo tareas independientes. Si falla dos veces en lo mismo, lo resuelve la sesión principal.

## Todo queda registrado

Cualquier comportamiento debe poder explicarse después solo con los registros, sin repetir la corrida.

| Nivel | Qué se registra |
|---|---|
| Worker | Qué hace en cada momento, qué eligió, entre qué alternativas y cuánto tardó |
| Reparto | Qué sector recibe cada worker, por qué ese, qué otros había libres y por qué alguien espera |
| Coordinación | Colas y recursos compartidos: depósito, lava, cofres, vecinos |
| Sistema | Errores, reintentos, rechazos del servidor, red y memoria |

Una función nueva no está terminada si no deja registro de lo que decide.

## Ciclo para investigar, depurar y optimizar

1. **Observar:** partir de los registros, no de suposiciones. Si falta el dato, primero se agrega el registro.
2. **Ubicar:** decir en qué nivel está el problema y cuánto cuesta.
3. **Explicar:** plantear una causa y comprobarla con los datos antes de tocar código.
4. **Priorizar:** ordenar por ganancia esperada y anotarlo en `TODO.md`. El usuario elige.
5. **Cambiar:** un problema a la vez, en la prueba más pequeña que lo muestre.
6. **Comparar:** antes y después en las mismas condiciones, mirando también qué empeoró.
7. **Guardar:** resultado, decisión y pendientes en el repositorio, también si no funcionó.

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
| `20`, `21`, `22` | Grabación completa de cada corrida; simulador para optimizar sin abrir el juego; reglas del juego que reproduce |
| `23` | Heurística por pesos: qué hacer en cada momento |
| `24` | Cómo retomar el simulador (temporal) |
| `resultados/` | Mediciones y sesiones analizadas |
