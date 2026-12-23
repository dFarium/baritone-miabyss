# Distributed Mining Orchestrator

- `docs/00-prompt-inicial.md`: especificación original del usuario. Es la referencia de alcance; no modificarla.
- `docs/01-analisis-inicial.md`: hallazgos, huecos y plan por partes.
- `docs/02-diseno-benchmark.md`: parte 1, diseño del benchmark (aprobado).
- `bench/`: entorno del benchmark en TypeScript sobre Node 24, sin dependencias de ejecución. Partes 2 y 3 terminadas; sigue la parte 4 (controladores y corridas).
- `docs/resultados/`: mediciones y sesiones analizadas.
- `bench-probe/`: plugin de Paper que registra roturas y MSPT desde el servidor (`/bench start <nombre>`, `/bench stop`).
- `mining-probe/`: mod pasivo de registro para la instancia 1.21.11 del usuario. En el servidor real el usuario juega a mano; el mod nunca debe actuar, enviar paquetes ni mostrar lo que detecta.

Versión objetivo: **Minecraft 26.3** (Java 25). Decisión del usuario del 2026-12-23: el servidor real corre hoy Cartridge 1.21.11, pero espera que pase a 26.3 en unas semanas y usará el software en un par de meses. `mining-probe` compila para ambas (`-Pmc=26.3`); en la instancia del usuario va la de 1.21.11 mientras el servidor no cambie.

Destino final: un servidor propio del usuario, clon de Mine in Abyss con la misma configuración pública, para jugar con amigos (aclarado el 2026-12-23). No es el servidor público.

Reglas:
- Trabajar por partes, en el orden del plan. No adelantar funcionalidades de partes posteriores.
- Si una decisión se aparta de la especificación, avisar y documentar el motivo.
- Distinguir siempre hechos confirmados, cálculos, hipótesis y resultados experimentales.
- Solo servidores locales o expresamente autorizados. Mine in Abyss prohíbe Baritone en su servidor público.
- Responder y documentar en español.
