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

`npm run bench:team -- --workers=N --rep=R [--pasadas=P | --alto=A] [--lento=Wn:s]` (N de 1 a 8; el área va de y = 63 − A a 62, con A = 5P y P = 1 por defecto; se hace en pasadas de 5 y la última con lo que sobre; el tope de segundos es 600 por pasada) abre un servidor `cartridge-orey` y N juegos, cada uno en una franja contigua de 16 x 32 x 5 que hace en dos sectores, con 245 ms para todos. Los juegos se lanzan con `java` a partir de la línea de comandos que deja una sola invocación de Gradle. Cada 20 s añade el avance a `progreso.jsonl`; al final escribe `summary.json` con los datos por worker y globales. Se cierra todo si quedan menos de 1,5 GB libres.

Con `--workers=1`, `--prueba=ninguna|pausa|visita|corte|visita-pausa|visita-corte|rampa|lleno|deposito-corte` (por defecto `ninguna`) interrumpe la excavación a mitad del segundo sector: `pausa` la detiene 15 s, `visita` la manda a la esquina de entrada del primer sector y la hace volver, y `corte` mata el juego, lo abre de nuevo y retoma con el estado guardado (`estado-W1.json`; los ticks del segundo juego van en `client-ticks-W1-2.jsonl`). `visita-pausa` pausa 10 s cuando el jugador lleva 10 bloques de la ida (según el servidor), y luego completa la visita y vuelve. `visita-corte` mata el juego en ese mismo punto: la visita no se reenvía y el worker debe volver andando al punto de trabajo guardado. `summary.json` añade `prueba`: cuándo se pidió, cuánto tardó en soltarse, cuánto duró, a qué distancia del punto de trabajo retomó y, de cada traslado (con Baritone), segundos, bloques y paquetes por segundo. Con un worker no vale ninguna corrida con bloques sin picar, roturas fuera del área u objetos sin recoger, ni con roturas durante un traslado o bloques colocados. Va con `node src/team-cli.ts --ports=100 --workers=1 --prueba=pausa` (`npm run` se come las opciones). 
`--prueba=rampa` prepara una rampa de peldaños junto al área (2 de ancho, separada por un bloque y comunicada por una puerta de 1) con un cofre doble en la superficie, y a mitad del segundo sector manda al worker hasta él y de vuelta, sin depositar. `--deposito` (solo con un worker y hasta 10 de alto) sustituye el vaciado por RCON: el worker sube a depositar al acabar cada sector o con 3 casillas libres o menos, y `bench-probe` vacía el cofre en cada tick y cuenta lo recibido (`/bench sink x y z`). Admite `--prueba=lleno` (22 casillas de tierra al empezar, para forzar un viaje a mitad de sector) y `--prueba=deposito-corte` (mata el juego cuando el cofre lleva 5 montones). `summary.json` añade `deposito`: de cada viaje, motivo, casillas libres al salir, segundos de ida, traspaso y vuelta, montones y paquetes por segundo; y lo recogido, dado, entregado y final por tipo. Invalidan la corrida que entregado + final no sea recogido + dado, que falte el pico o la reserva de 64 de piedra, o un viaje sin terminar.

Las pruebas del núcleo del worker se ejecutan con `gradlew build test` en `bench-client/` (con `-PbaritoneJar=`).

Con varias pasadas cada worker alterna el orden de sus sectores y baja por un pozo propio. **El piso completo se termina antes de bajar:** cuando todos acaban sus sectores, el runner manda `repaso` y cada uno repasa su franja entera, objetos y bloques, y avisa `piso`; cuando avisan todos, el runner comprueba por RCON que no quede ningún bloque en el piso y solo entonces manda `adelante`. Si queda algo, o un repaso agota su tope, la corrida falla. El cliente conserva la protección de no salir de su franja donde un vecino haya bajado y falla si queda bajo su suelo.

`--lento=W3:30` deja a ese worker quieto 30 s de juego tras cada sector (actividad `pausa`), para probar la espera de los demás. `summary.json` incluye por worker los segundos en espera, repaso y pausa, los bloques/s con y sin espera ni pausa, y por pasada cuándo empezó, terminó sus sectores y dio el piso por limpio; en `pisos`, cuándo se cerró cada uno y cuántas roturas por debajo se habían hecho antes (debe ser 0).

Si un worker falla, se cae, se queda 120 s sin avanzar o agota el tope, se detiene a todos y la carpeta de la corrida guarda `fallo.txt` (worker, posición, pasada, sector y actividad), los ticks, `server-events.jsonl`, `carga.json`, los registros de cada cliente y `progreso.jsonl`. Un cliente que espere más de 10 minutos un permiso del runner también falla.

## Al medir

- Comparar con la misma configuración, número de workers y velocidad del juego. Anotar el commit y cuántas corridas son.
- Revisar cada corrida alrededor de un minuto después de lanzarla: que haya arrancado y avance.
- No editar ni compilar en la carpeta desde la que se mide: usar un worktree aparte.
- Otra corrida en paralelo necesita otro `--ports` y memoria libre, y puede alterar los tiempos de ambas.
- `runs/` no va al repositorio: el resumen se copia a `docs/resultados/`.
