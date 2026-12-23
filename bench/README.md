# mining-bench

Entorno local y reproducible para el benchmark de [docs/02-diseno-benchmark.md](../docs/02-diseno-benchmark.md).

Requisitos: Windows, Node 24 o superior y JDK 25. La primera vez descarga Paper y Toxiproxy y comprueba su hash.

| Comando | Qué hace |
|---|---|
| `npm run up` | Levanta servidor, terrenos y latencia de 245 ms. Ctrl+C lo detiene |
| `npm run up -- 100` | Igual, con otro perfil: `0`, `100`, `245`, `350`, `245j20`, `245j60` |
| `npm run kit` | Con `up` en marcha y tú conectado: restaura `piedra`, te lleva ahí y te da el pico y Haste II |
| `npm run verify` | Comprueba terrenos y latencias (unos 30 s) |
| `npm test` / `npm run check` | Pruebas unitarias / tipos (`npm install` antes de `check`) |

- Conéctate a `127.0.0.1:25565` para jugar con latencia, o a `127.0.0.1:25566` sin ella.
- El servidor no autentica jugadores, por eso solo escucha en localhost.
- Mundo, registros y descargas quedan en `.runtime/`, que se puede borrar.
- Los terrenos (`src/terrain.ts`) están en y=60..62 y z=0: `piedra` en x=0, `sector` en x=96, `mineral` en x=160.
