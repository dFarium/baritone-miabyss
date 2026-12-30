# Traza del worker: en qué se va cada tick

Pedido del usuario, 2026-12-29: medir el tiempo de cada estado, promediado sobre 8 workers, para decidir qué optimizar primero. Interesa sobre todo qué viajes sobran y qué se podría hacer mientras se viaja. **La traza solo registra: no cambia lo que hace el worker ni envía paquetes.**

## Campos nuevos de cada línea de `client-ticks-Wn.jsonl`

Se añaden a los actuales; `activity` no cambia. Los que no vienen al caso se omiten.

| Campo | Significado |
|---|---|
| `do` | Estado fino, uno de la tabla de abajo. Siempre presente |
| `walk` | `true` si en este tick hay teclas de movimiento pulsadas o Baritone en ruta |
| `block` | `[x,y,z]` del bloque que se pica, apunta o pone |
| `goal` | `[x,y,z]` del punto al que se camina |
| `item` | Número de entidad del objeto que se persigue o se espera |
| `reach` | Solo cada 5 ticks y cuando `do` no es `mina-*`: `true` si desde aquí se podría picar ya algún bloque de su sector (alcance y línea de visión reales) |
| `yaw`, `pitch` | Hacia dónde mira, con un decimal |

## Estados

| Grupo | `do` | Cuándo |
|---|---|---|
| Minar | `mina-piedra`, `mina-mineral` | Se golpea o se rompe un bloque en este tick |
| | `mina-pausa` | Excavando, parado y sin golpear: entre bloques o esperando al servidor |
| Moverse | `mueve-carril` | Avanza por el sector sin golpear |
| | `mueve-baja` | Abre o baja el pozo de entrada, sin golpear |
| | `mueve-sector` | Va a su sector |
| | `mueve-deposito` | Va al depósito, o de un cofre a otro |
| | `mueve-cuarto` | Va al cuarto seguro o se retira |
| Objetos | `objeto-camino` | Va a por un objeto |
| | `objeto-espera` | Parado hasta que caiga o se deje recoger |
| Paredes | `pared-busca` | Decide qué toca, sin moverse |
| | `pared-camino` | Se acerca a un punto de la pared |
| | `pared-mina`, `pared-parcha`, `pared-recoge` | Saca mineral, pone piedra, recoge lo caído |
| | `pared-espera` | Espera tras romper o poner |
| Depósito | `depo-cofre`, `depo-mesa`, `depo-lava`, `depo-mochila`, `depo-picos`, `depo-comida`, `depo-pociones` | Parado usando cada cosa |
| | `depo-cola` | Espera a que otro deje el sitio, o sin sitio donde guardar |
| Consumir | `come`, `bebe` | |
| Repaso | `repaso-camino`, `repaso-mira` | Del final del sector o asignado |
| Espera | `espera-sector` | Sin asignación, fuera del cuarto |
| | `espera-cuarto` | Dentro del cuarto seguro |
| | `espera-otro` | Pausa, sin pico, muerto u operador |
| | `otro` | Nada de lo anterior; debe quedar por debajo del 1 % |

Si en un tick se camina y se golpea a la vez, manda `mina-*`, con `walk: true`.

## Cómo se resume

`npm run perfil -- <carpeta de la corrida>...` (`bench/src/profile.ts`):

- La ventana de cada worker va de su primera asignación al final de la última.
- Cada tick vale lo que duró, no 50 ms fijos.
- Promedio de los workers, con el mínimo y el máximo, en porcentaje, segundos por sector excavado y segundos por cada 1.000 bloques.
- Las esperas por falta de sector van aparte y los porcentajes se dan también sin ellas.
- Viaje aprovechable: el tiempo de `walk` sin `mina-*`, y de él la parte con `reach: true`.
