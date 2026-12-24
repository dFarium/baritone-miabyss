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

## Variantes de servidor (fase D)

`--variante=<id>` en `bench`, `bench:par` y `up` elige el servidor: `paper` (por defecto), `vanilla`, `cartridge` o `cartridge-orey`. Las tres últimas solo admiten 26.3 y se descargan con hash fijado. Cada una usa su carpeta y su mundo (`.runtime/server…-<id>`), y el id de la corrida lleva el sufijo.

- `vanilla` no carga `bench-probe`: los bloques salen del recuento del mundo, el TPS del reloj del juego y el MSPT p95 de `tick query`, que solo cubre los últimos 100 ticks.
- `cartridge-orey` genera vetas con `config/orey.yml`. Admite que el plugin cuente más roturas que bloques faltan (`repuestos`) y anota los avisos de veta (`vetas`).
- Orey marca los bloques que pone y `/fill` no borra la marca: una posición con mineral sin picar no vuelve a sortear al rehacer el terreno. Borra la carpeta de la variante para partir de cero.

Ejemplo: `npm run bench -- --fase=D --variante=cartridge-orey`

## Varios workers en un servidor

`npm run bench:team -- --workers=N --rep=R` (N de 1 a 8) abre un servidor `cartridge-orey` y N juegos, cada uno en una franja contigua de 16 x 32 x 5 que hace en dos sectores, con 245 ms para todos. Los juegos se lanzan con `java` a partir de la línea de comandos que deja una sola invocación de Gradle. Cada 20 s añade el avance a `progreso.jsonl`; al final escribe `summary.json` con los datos por worker y globales. Se cierra todo si quedan menos de 1,5 GB libres.
