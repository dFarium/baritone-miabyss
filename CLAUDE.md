# Distributed Mining Orchestrator

- `TODO.md`: mapa de ruta con el estado de cada tarea. Actualizarlo al cerrar cada una.
- `docs/00-prompt-inicial.md`: especificación original del usuario. Es la referencia de alcance; no modificarla.
- `docs/01-analisis-inicial.md`: hallazgos, huecos y plan por partes.
- `docs/02-diseno-benchmark.md`: parte 1, diseño del benchmark (aprobado).
- `bench/`: entorno del benchmark en TypeScript sobre Node 24, sin dependencias de ejecución. Partes 2 y 3 terminadas; parte 4 en curso. `npm run bench:par` reparte las corridas entre 4 instancias.
- `docs/03-diseno-controlador.md` y `docs/04-fases-b-y-d.md`: borradores del controlador propio y de las fases siguientes.
- `docs/05-contexto-operativo.md`: lo que el usuario ya respondió sobre el área, el permiso y sus preferencias. **Leerlo antes de preguntarle algo.**
- `docs/06-adr-controlador.md`: decisión aprobada de controlador, carril, sectores y workers.
- `docs/07-base-worker.md`: diseño de la base del worker (parte 6).
- `docs/08-deposito.md`: diseño del depósito (parte 6).
- `docs/09-maldicion-y-subida.md`: qué pasa al subir en cada capa y opciones para el depósito.
- `docs/10-orquestador.md`: diseño del orquestador (parte 7), adelantado con permiso del usuario el 2026-12-24.
- `docs/11-paredes.md`: diseño del mineral de las paredes y el parchado (parte 6).
- `docs/12-mod-y-orquestador.md`: conexión del mod con el orquestador.
- `docs/13-dashboard.md`: diseño del dashboard (parte 8).
- `docs/14-herramientas.md`: picos, tipo de piedra y compactado (parte 6).
- `docs/15-pociones-y-comida.md`: pociones de Haste II y comida (parte 6).
- `docs/16-seguridad.md`: mobs, retirada, cuarto seguro y muerte (parte 6).
- `docs/17-mochilas.md`: mochilas ShulkerPacks (parte 6).
- `docs/18-arranque-y-mapa.md`: arranque del worker desde un juego normal y límites de altura del mapa.
- `docs/19-traza.md`: estados finos del worker en cada tick y cómo se resumen (`npm run perfil`, desde `bench/`).
- `docs/resultados/`: mediciones y sesiones analizadas.
- `bench-client/`: mod que ejecuta los controladores del benchmark, incluido el propio. Solo actúa en 127.0.0.1.
- `orchestrator/`: orquestador en .NET 10 con PostgreSQL. Pruebas desde esa carpeta: `dotnet test --solution Orchestrator.slnx`.
- `dashboard/`: página en Vue 3 que sirve el orquestador. Recorrido en navegador: `npm run recorrido`.
- `bench-probe/`: plugin de Paper que registra roturas y MSPT desde el servidor (`/bench start <nombre>`, `/bench stop`).
- `mining-probe/`: mod pasivo de registro para la instancia 1.21.11 del usuario. En el servidor real el usuario juega a mano; el mod nunca debe actuar, enviar paquetes ni mostrar lo que detecta.

Versión objetivo: **Minecraft 26.3** (Java 25). Decisión del usuario del 2026-12-23: el servidor real corre hoy Cartridge 1.21.11, pero espera que pase a 26.3 en unas semanas y usará el software en un par de meses. `mining-probe` compila para ambas (`-Pmc=26.3`); en la instancia del usuario va la de 1.21.11 mientras el servidor no cambie.

Destino final: un servidor propio del usuario, clon de Mine in Abyss con la misma configuración pública, para jugar con amigos (aclarado el 2026-12-23). No es el servidor público.

Actualización del 2026-12-23: el usuario informa que el staff de Mine in Abyss le aprobó usar la herramienta una sola vez, para completar el área que van a limpiar, con la condición de no sobrecargar el servidor. Las pruebas siguen siendo locales. Sobre los límites, el usuario aclaró el 2026-12-24 que son amplios y que le avisarán si debe bajar la cadencia. **El usuario confirmó el permiso el 2026-12-25.** La tarea real será en unos meses; hasta entonces todo sigue en local y `bench-client` conserva su bloqueo a 127.0.0.1. El servidor de destino y el área se configurarán desde el dashboard en ese momento (pedido del usuario, 2026-12-25).

Antecedente contado por el usuario: ya usó 8 Baritone clásicos independientes, en horas con poca gente, más él minando con Haste, y no notó efecto en el servidor. Tampoco hubo problema con los objetos en el suelo: el servidor usa un plugin que los compacta. Interpreta que "no sobrecargar" se refiere sobre todo a no saturar de paquetes la conexión (interpretación suya, no confirmada por el staff). Requisito: ningún worker envía más paquetes que un jugador normal, y como máximo una rotura por tick.

Reglas:
- Trabajar por partes, en el orden del plan. No adelantar funcionalidades de partes posteriores.
- Probar cada función por separado y en un área acotada, la más pequeña que cubra el problema. Las pruebas de punta a punta y el piso real de 128 × 128 van al final de todo, con la solución completa (pedido del usuario, 2026-12-24).
- Si una decisión se aparta de la especificación, avisar y documentar el motivo.
- Distinguir siempre hechos confirmados, cálculos, hipótesis y resultados experimentales.
- Solo servidores locales o expresamente autorizados. Mine in Abyss prohíbe Baritone en su servidor público, salvo el permiso puntual descrito arriba y dentro de sus límites.
- Responder y documentar en español.

Reparto del trabajo (pedido del usuario del 2026-12-24, para gastar menos tokens):
- **La sesión principal supervisa.** Decide el diseño, escribe el encargo, revisa el diff y los datos, habla con el usuario y hace los commits.
- **El agente `implementador` (Sonnet) ejecuta** las tareas acotadas. El encargo lleva objetivo, archivos, decisiones ya tomadas y criterio de terminado.
- Se hace directamente, sin delegar, lo que cueste menos que explicarlo: cambios de pocas líneas o leer un resultado.
- Para corregir un trabajo, se continúa el mismo agente en vez de abrir otro. Uno a la vez, salvo tareas independientes.
- Las corridas largas las lanza la sesión principal: un agente no debe quedarse esperando.
- Si Sonnet falla dos veces en lo mismo, lo resuelve la sesión principal.
