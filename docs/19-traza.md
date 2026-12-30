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
| `reach` | Solo cada 5 ticks y cuando no se golpea: `true` si desde aquí se podría picar ya algún bloque de su sector (alcance y línea de visión reales) |
| `yaw`, `pitch` | Hacia dónde mira, con un decimal |

## Estados

| Grupo | `do` | Cuándo |
|---|---|---|
| Minar | `mina-piedra`, `mina-mineral` | Se golpea o se rompe un bloque en este tick |
| | `mina-servidor` | Excavando, parado y sin golpear, con una rotura hace menos de 0,5 s que el servidor aún puede rechazar. Es un indicio, no prueba que espere por eso |
| | `mina-ritmo` | Igual, con un bloque elegido que el tope de cadencia no deja golpear |
| | `mina-busca` | Igual, por cualquier otra causa: no ve un bloque que picar |
| Moverse | `mueve-carril` | Avanza por el sector sin golpear |
| | `mueve-baja` | Abre o baja el pozo de entrada, sin golpear |
| | `mueve-sector` | Va a un sector recién asignado, hasta llegar la primera vez |
| | `mueve-vuelta` | Vuelve a un sector en el que ya estuvo: del depósito, del cuarto o de un acceso |
| | `mueve-deposito` | Va al depósito: el primer trayecto del viaje |
| | `mueve-cofres` | Ya en el depósito, de un sitio a otro |
| | `mueve-cuarto` | Va al cuarto seguro o se retira |
| Objetos | `objeto-camino`, `objeto-espera` | Mientras excava: va a por un objeto; parado hasta que caiga o se deje recoger |
| | `objeto-final-camino`, `objeto-final-espera` | Lo mismo, ya terminado de excavar el sector o en un repaso |
| Paredes | `pared-busca` | Decide qué toca, sin moverse |
| | `pared-camino` | Se acerca a un punto de la pared |
| | `pared-mina`, `pared-parcha`, `pared-recoge` | Saca mineral, pone piedra, recoge lo caído |
| | `pared-espera` | Entre dos bloques puestos, hasta que el tope deja romper, o asentándose antes de cerrar el sector |
| Depósito | `depo-cofre`, `depo-mesa`, `depo-lava`, `depo-mochila`, `depo-picos`, `depo-comida`, `depo-pociones` | Parado usando cada cosa |
| | `depo-cola` | Espera a que otro deje el sitio, o sin sitio donde guardar |
| Consumir | `come`, `bebe` | |
| Repaso | `repaso-camino`, `repaso-mira` | Del final del sector o asignado |
| Espera | `espera-sector` | Sin asignación, fuera del cuarto |
| | `espera-cuarto` | Dentro del cuarto seguro |
| | `espera-otro` | Pausa, sin pico, muerto u operador |
| | `otro` | Nada de lo anterior; debe quedar por debajo del 1 % |

Si en un tick se camina y se golpea a la vez, manda `mina-*`, con `walk: true`.

## Elecciones

Pedido del usuario, 2026-12-29: poder ver si el mineral, el objeto o la ruta que elige es el que convenía desde donde estaba. En el tick en que elige un destino nuevo se añade `choice`:

```json
{"of": "pared", "to": [447, 40, 12], "n": 5, "all": [[447, 40, 12], [447, 41, 3]]}
```

| `of` | Elige entre |
|---|---|
| `pared` | Mineral de la pared por sacar |
| `parche` | Huecos por tapar |
| `punto` | Sitios desde los que actuar sobre un bloque de la pared |
| `objeto` | Objetos que se pueden recoger |
| `cofre` | Sitios del depósito que sirven para lo que toca |

- `all` lleva los candidatos que el worker conocía, incluido el elegido, hasta 24 y los más cercanos; `n`, cuántos había.
- Solo cuando el destino cambia, no en cada tick.
- El orden de los bloques de piedra no se anota: va por carriles y se reconstruye con `block`.

El más cercano en línea recta no es siempre el mejor. Es una señal de dónde mirar, no un veredicto.

## Cómo se resume

`npm run perfil -- <carpeta de la corrida>...` (`bench/src/profile.ts`):

- La ventana de cada worker va de su primera asignación al final de la última.
- Cada tick vale lo que duró, no 50 ms fijos.
- Promedio de los workers, con el mínimo y el máximo, en porcentaje, segundos por sector excavado y segundos por cada 1.000 bloques.
- Las esperas por falta de sector van aparte y los porcentajes se dan también sin ellas.
- Viaje aprovechable: el tiempo de `walk` sin `mina-*`, y de él la parte con `reach: true`.
- Elecciones, por tipo: cuántas; en cuántas no fue el más cercano y cuántos bloques de más; y lo caminado hasta llegar frente a la línea recta.
- Orden de cada tanda (`pared` y `parche` de un sector, `objeto`): la suma de distancias en el orden real frente a la de un orden corto calculado con los mismos puntos y el mismo inicio. Es aproximado: algunos aparecen a mitad de la tanda.

## Tareas: cuánto cuesta cada una

Pedido del usuario, 2026-12-29: no solo el tiempo por estado, también si una tarea compensa. «Si hay 3 minerales que picar, no se vaya a demorar 30 segundos.»

Una tarea es un tramo seguido del mismo grupo, aunque cambie de estado por dentro; se une con la siguiente si las separa menos de 1 s de otra cosa.

| Tarea | Va de | Unidades |
|---|---|---|
| Pared | el primer al último `pared-*` del sector | minerales sacados y huecos tapados |
| Objetos | cada tanda de `objeto-*` | objetos recogidos por el worker en ese tramo (`pickup` del servidor) |
| Depósito | `mueve-deposito` hasta el fin de `mueve-vuelta`; en mochilas, solo `depo-mochila` | montones entregados o guardados |
| Repaso | cada tanda de `repaso-*` | — |
| Excavar | lo demás con sector asignado | bloques |

Por cada tipo:

- Cuántas, duración media, mediana y peor, y **segundos por unidad**.
- Reparto por dentro: caminando, actuando y parado.
- Las 10 más caras por unidad, con worker, segundo y lugar.
- Umbral de comparación: el mineral de dentro del sector y el bloque de piedra cuestan lo que se mida en `mina-*`. Así «3 minerales en 30 s» se lee como cuántos bloques se dejaron de picar.
