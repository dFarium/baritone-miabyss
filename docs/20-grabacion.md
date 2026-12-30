# Grabación completa: analizar sin abrir Minecraft

Pedido del usuario, 2026-12-29: que sea la última vez que se amplían los registros. Con una corrida grabada se debe poder reconstruir qué sabía cada worker, qué decidió y por qué, y probar otras heurísticas sin abrir el juego.

## Principio

Se graban **hechos y entradas**, no conclusiones: el mundo y sus cambios, lo que vio cada worker, cada decisión con todo lo que consideró, y cada acción con su resultado. Estados, tiempos y distancias se calculan después. `client-ticks-Wn.jsonl` y `npm run perfil` ([docs/19](19-traza.md)) siguen igual.

Una grabación está completa si pasa la [comprobación automática](#comprobación-automática), no porque la lista de campos parezca larga.

La grabación solo observa: no cambia decisiones, no envía paquetes y nunca frena el juego.

## Cuándo se graba

Decisión del usuario, 2026-12-29: **la grabación completa es solo para diagnosticar y optimizar.** En el uso real, con el dashboard, el registro es escueto: el estado actual de cada worker y lo reciente, temporal y no todo.

- Banco: grabada por defecto; `--sin-grabacion` la apaga.
- Juego normal (`worker.json`): apagada por defecto; `"grabar": true` la enciende para diagnosticar algo concreto.
- **Pendiente:** el reparto se guarda siempre en `dispatch_log`. Falta un interruptor y borrar lo antiguo para el uso real.

## Archivos de una corrida

| Archivo | Lo escribe | Contenido |
|---|---|---|
| `grabacion-Wn.jsonl.gz` | Mod | Lo que vio, decidió e hizo ese worker |
| `grabacion-servidor.jsonl.gz` | `bench-probe` | La verdad del servidor |
| `reparto.jsonl.gz` | Orquestador, exportado por el banco | Cada decisión de reparto y cada espera |
| `manifest.json` | Banco | Todo lo necesario para interpretarla |

Durante la corrida son JSONL sin comprimir, que sobreviven a un cierre; el banco los comprime al recogerlos.

## Reglas comunes

- Una línea por hecho, con `k` (tipo) y `t` (tick propio de quien escribe, desde 0).
- Primera línea: `{"k":"cab","v":1,...}`, con la versión del formato. Un cambio incompatible sube `v`.
- Relojes: cada línea `t` del mod y cada línea `tick` del servidor llevan `ms` (reloj del PC) y `gt` (tiempo de juego del mundo). Con `gt` se cruzan worker, servidor y reparto.
- Posiciones de entidades con 3 decimales; casillas, enteras.
- En las líneas periódicas, **un campo omitido no cambió**. La primera los lleva todos.
- Ids de entidad: los del juego, iguales en el servidor y en el cliente.
- Regiones de bloques: `{"min":[x,y,z],"max":[x,y,z],"pal":["minecraft:air",...],"rle":[[índice,cuántos],...]}`, en orden y, z, x. La paleta lleva el estado completo del bloque, con propiedades.
- Sin topes de cantidad. Si la cola de escritura se llena, se cuenta en `{"k":"perdidos","n":…}` y la grabación queda incompleta.

## Worker: `grabacion-Wn.jsonl`

| `k` | Cuándo | Campos |
|---|---|---|
| `cab` | Al empezar | Worker, compilación, versión del juego, configuración recibida (sector, área, accesos, depósito, cuotas, `pace`), valor de cada constante que use una decisión, alcance y dimensiones del jugador |
| `t` | Cada tick | `ms`, `gt`, `pos`, `vel`, `yaw`, `pitch`, teclas pulsadas, corre, en suelo, choca, en fluido, casilla de la mano, bloque a medias y progreso, vida, comida, saturación, efectos con duración, ping, paquetes enviados por tipo, duración del tick, tarea al mando y los campos `do`, `activity`, `state` |
| `zonas` | Cambian las zonas en las que mira bloques | `grupo` (`sector` o `depot`) y `cajas`, también vacías |
| `region` | Al recibir un sector, y al cargarse un chunk de su zona | Bloques que ve el cliente: el sector y 8 más por lado; el depósito y sus accesos |
| `b` | Cambia un bloque en el cliente dentro de esas zonas | `p`, `de`, `a`, `por`: `prediccion`, `servidor` o `rechazo` (el servidor deshizo lo predicho) |
| `e+`, `e`, `e-` | Aparece, cambia o desaparece un objeto, mob o jugador a la vista | id, tipo, objeto y cantidad, `pos`, `vel`, en suelo; al irse, quién lo recogió si el servidor lo dice. `e`: si se movió ≥ 0,05 o cambió la cantidad |
| `inv` | Cambia una casilla | Casilla, objeto, cantidad, durabilidad, encantamientos |
| `cont` | Se abre, cambia o cierra un contenedor | Tipo, posición y contenido |
| `a` | Cada acción enviada | Empezar, terminar o cancelar una rotura; poner; usar; clic; soltar; cambiar de casilla; con posición, cara y número de secuencia |
| `ack` | El servidor confirma una secuencia | Número |
| `d` | Se decide algo | Ver [Decisiones](#decisiones) |
| `df` | Termina lo decidido | `id`, `fin`: `hecho`, `llego`, `cambio`, `abandono`, `imposible`, `interrumpido`; y el motivo |
| `nav` | Viaje con Baritone | Destino, ruta calculada, recálculos y resultado |
| `msg` | Mensaje del orquestador o hacia él | Sentido, tipo y cuerpo; **sin el token** |
| `aviso` | Aviso o excepción | Texto y traza |

### Decisiones

```json
{"k":"d","t":812,"id":97,"of":"objeto","h":"mas-cercano@1","desde":[451.2,38,7.9],"en":{"repasando":true},
 "cand":[{"p":[452.1,38,9.4],"id":3312,"q":"minecraft:coal","edad":44,"s":[1.75]},
         {"p":[449.0,38,3.1],"id":3290,"q":"minecraft:stone","edad":160,"x":"abandonado"}],
 "a":0,"previa":96}
```

- `h`: nombre y versión de la heurística. Cambiar el criterio sube la versión.
- `en`: todo lo que influyó y no está en otra línea.
- `cand`: **todos** los candidatos, también los descartados. `s`: puntaje, de menor a mayor y por orden de desempate. `x`: motivo del descarte.
- `a`: índice del elegido en `cand`, o `null` si no se eligió ninguno, con `motivo`.
- Se escribe al cambiar el elegido o el conjunto de candidatos o sus descartes, no en cada tick.

| `of` | Decide |
|---|---|
| `tarea` | Qué tarea toma el mando y por qué no las demás |
| `bloque` | Qué bloque se golpea; candidatos, los que se probaron con el rayo y por qué falló cada uno |
| `carril` | Qué tramo sigue, y si se termina, se repasa o se retrocede |
| `objeto` | A por qué objeto se va o se espera |
| `paso` | Qué toca en la pared (picar, tapar, recoger), con hueco y hondura |
| `punto` | Desde dónde actuar |
| `ruta` | En línea recta o con Baritone |
| `cofre`, `deposito` | A qué sitio, qué se guarda y qué se conserva |
| `pico`, `reponer`, `mochila`, `compactar`, `quemar` | Qué herramienta o montón y por qué |
| `consumir` | Comer o beber ahora o no |
| `seguridad` | Retirarse, esperar o seguir, con las amenazas vistas |

## Servidor: `grabacion-servidor.jsonl`

| `k` | Contenido |
|---|---|
| `cab`, `region` | Versión, plugins, reglas del mundo, y los bloques de toda la zona (área y 16 más por lado, depósito, cuarto) **al empezar y al terminar** |
| `tick` | `ms`, `gt`, MSPT; posición de cada jugador si cambió; ping cada 20 ticks |
| `b` | Todo cambio de bloque, con causa y jugador si se conoce. Los que no disparan evento salen de un barrido repartido entre ticks, con `por: "barrido"` |
| `o+`, `o`, `o-` | Objeto que aparece (de qué bloque), se posa, se fusiona, o se va: recogido, caducado o quemado |
| `cont` | Contenido de los contenedores de la zona al empezar, en cada cambio y al terminar |
| `inv` | Inventario de cada jugador al empezar y al terminar |
| `mob`, `dano`, `muerte` | Aparición, posición cada 5 ticks, daño y muerte |
| `cancelado` | Rotura o puesta que un plugin o el servidor no aceptó |

Se escribe en disco sobre la marcha y fuera del hilo principal. `server-events.jsonl` no cambia.

## Reparto: `reparto.jsonl`

Una línea por vuelta de reparto en la que algo cambió, se asignara o no: `gt` no existe aquí, solo `ms`.

- Todos los sectores del piso, con su estado, y todos los workers: conectado, estado, último sector, límite de activos.
- Por cada worker libre, una decisión con el formato de arriba: candidatos con distancia, descartados con motivo (`ocupado`, `inalcanzable`, `espera al repaso`), elegido, y si espera, por qué.
- Asignaciones que terminan, vencen o se devuelven.

Va en una tabla nueva, solo con altas, para que exista también fuera del banco.

## Manifiesto

Commit y si había cambios sin guardar, comando y configuración completos, versiones y huellas de mods y plugins, semilla del mundo, perfil de red y RTT medido, equipo (CPU, RAM, Java), desfase entre relojes y resultado de la comprobación.

## Comprobación automática

Al cerrar cada corrida, y a mano con `npm run comprueba-grabacion -- <carpeta>`:

1. **Mundo:** región inicial del servidor + sus cambios = región final.
2. **Vista del worker:** su región + sus cambios coincide al final con el servidor.
3. **Inventarios y cofres:** estado inicial + cambios = estado final.
4. **Continuidad:** sin ticks perdidos; toda acción con su confirmación o su rechazo.
5. **Decisiones:** toda `d` tiene un `df`; el elegido está entre los candidatos y **es el de menor puntaje entre los no descartados**. Si no, falta grabar algo que influyó.
6. **Objetos:** todo el que aparece termina recogido, fusionado, perdido o en el suelo.

Un fallo marca la grabación como incompleta y dice qué falta. No invalida la corrida.

## Qué permitirá

1. **Repetir:** pasar la grabación por otra heurística y ver dónde habría elegido distinto.
2. **Simular** ([docs/21](21-simulador.md)): partir del estado inicial y avanzar con un modelo de caminar, picar y recoger, calibrado con las propias grabaciones. Antes de confiar en él debe reproducir los tiempos reales con menos de un 10 % de diferencia.
3. **Confirmar en el juego** solo la mejor.

## Límites

- Si otra heurística elige distinto, lo que pasa después ya no está grabado: hace falta el simulador.
- Las vetas de Orey salen al azar: simulando, se usan las grabadas o se sortean.
- Lag, rechazos y rutas de Baritone se graban, pero sus valores en otra situación son una estimación.
- En el servidor real no hay `bench-probe`: allí solo quedan la vista de los workers y el reparto.

## Estado

Diseño del 2026-12-29. Probada en el juego con 2 workers: pasa 5 de 6 comprobaciones y cuesta 0,16 ms por tick ([resultado](resultados/2026-12-30-prueba-de-la-grabacion.md)).

- [x] Servidor (`bench-probe`): órdenes `bench zona`, `bench prepara` (copia la zona por porciones antes de empezar) y `bench fin-grabacion`.
- [x] Reparto: tabla `dispatch_log`, migración `Reparto`.
- [x] Banco: lector (`bench/src/recording.ts`), `npm run comprueba-grabacion` y `--sin-grabacion`.
- [x] Mod.
- [x] Corrida de prueba y coste de grabar.
- [ ] Durabilidad de los picos sin usar: no se anota y hace fallar la comprobación 3.

Por confirmar en el juego: el barrido mira 2.000 bloques por tick, unos 8,5 s por vuelta en un área de 4 × 4 sectores (cálculo); los vecinos de cada rotura, donde salen las vetas, se miran en el mismo tick.
