# Parte 6: picos, tipo de piedra y compactado

Fecha: 2026-12-25. Cubre la especificación §13. Los dos picos y las dos cuotas están **probados en el juego** con 1 worker ([resultados](resultados/2026-12-25-dos-picos.md)); el resto es diseño.

## Decisión del usuario (2026-12-25)

- **Fortuna** para los minerales, y compactarlos en bloques.
- **Toque de seda** para sacar `stone`, y un pico normal para `cobblestone`.
- **10 cofres dobles de `stone` y 10 de `cobblestone`** (34.560 + 34.560, 20 cofres). Son dos cuotas configurables.

## Dos picos, no tres

Fortuna no cambia lo que suelta la piedra: con ella también sale `cobblestone`. El pico de Fortuna hace de «normal» y cada worker lleva dos. Si uno lleva un pico sin encantamiento, sirve igual para `cobblestone`.

| Se rompe | Pico |
|---|---|
| Mineral | Fortuna; si no hay, uno sin Toque de seda; si no, el que haya |
| Lo demás, con la cuota de `stone` sin llenar | Toque de seda; si no hay, el otro |
| Lo demás, con la cuota de `stone` llena | Uno sin Toque de seda; si no hay, el que haya |

El encantamiento se lee del objeto, no de la casilla. La elección ocurre en `Miner.start`, por donde pasan todas las roturas.

## Cuotas

- `stoneQuota` cuenta solo `stone`; la nueva `cobbleQuota`, solo `cobblestone`. Primero se llena la de `stone`.
- Los cofres `stone` valen para las dos. No hace falta otra categoría: hay que poner los necesarios para la suma.
- Cada tipo va a la lava cuando su propia cuota está llena. La reserva de 64 para parchar puede ser de cualquiera de los dos.

## Compactado (segunda entrega)

**Probado en el juego** con 1 y 2 workers, con lava y con rampa ([resultados](resultados/2026-12-25-compactado.md)).

En una **mesa de trabajo junto al depósito**, antes de guardar. Se declara en `storage` con la categoría `crafting`: `chest` es la mesa y `stand`, donde pararse. Una como máximo; sin ella todo se guarda suelto, como hoy.

- **Qué:** solo lo que se deshace sin pérdida, de 9 en 9: carbón, hierro, cobre y oro crudos, redstone, lapislázuli, diamante y esmeralda. El cuarzo no: no se puede deshacer.
- **Cómo:** con el libro de recetas del juego, colocando el máximo, y recogiendo el resultado con mayúsculas. Son 2 acciones por tanda, no una decena de clics. El juego desbloquea la receta al recoger el material.
- **Lo que no llega a 9** se guarda suelto.
- **Nunca detiene el trabajo:** si la mesa no está, no se llega, falta la receta o el servidor no confirma, se guarda suelto y se anota en el registro. Lo que quede en la cuadrícula vuelve al inventario al cerrar.
- **Se da por hecho lo que confirma el servidor**, igual que en los cofres.

## Recambio de picos (tercera entrega)

**Probado en el juego** con 1 worker ([resultados](resultados/2026-12-25-recambio-picos.md)); el cambio al 25 %, solo con pruebas unitarias.

Decidido con el usuario (2026-12-25). Cofre `tools` en el depósito, uno o varios, con picos de recambio.

- **Cuándo:** en cada visita al depósito, que ya toca al acabar cada sector, se cambia el que esté **al 25 % o menos**: de ahí al 5 % da para unos 1.600 bloques, más que un sector. Así nadie se queda sin pico en un pozo sin salida. Además, al llegar al 10 % se pide un viaje aparte. **Con un 5 % ya no se usa**: así nunca se rompe. Si queda otro pico que sirva, se sigue con él hasta el viaje. Los dos umbrales son provisionales.
- **Cómo:** deja en el cofre el gastado y toma uno **del mismo tipo** (Toque de seda, Fortuna o sin ninguno) con más del 25 %; si urge, vale uno con más del 10 %. El recambio va a la casilla del que salió. Primero se toma y después se deja: nunca se queda sin pico.
- **Los gastados se quedan en el cofre** para que el usuario los repare, y no se vuelven a tomar: están por debajo del umbral.
- **Sin recambio:** `WAITING_FOR_OPERATOR`, aviso, y vuelve a mirar cada 15 s. Al reponer el cofre sigue solo. Si aún tiene un pico útil para lo que toca, no espera.
- Un pico irrompible o sin durabilidad no se vigila.
