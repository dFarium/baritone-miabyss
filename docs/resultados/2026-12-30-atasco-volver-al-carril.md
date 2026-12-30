# Atasco de 2 minutos al volver al carril

Corrida `2026-12-30-03-26-21`, W1, ticks 2942 a 5321: **2.380 ticks (119 s) empujando contra un bloque**, sin picar nada.

## Qué pasó (confirmado con la grabación y el código)

1. El worker terminó el tramo y fue a por un objeto, hasta `456.3, 38, 16.7`.
2. Para volver al final del carril camina en línea recta (`LaneController.goBack`).
3. En medio había tres minerales de veta sin picar, en `455,38,16`, `456,38,17` y `455,39,17`: columnas de un tramo que ya se había dado por hecho.
4. `goBack` no pica lo que estorba, esos bloques no están entre los candidatos (solo mira los tramos que faltan) y **no hay límite de tiempo** ni aviso de que no avanza.
5. Salió por casualidad: un objeto cumplió 3.000 ticks (`OLD_ITEM_TICKS`) y pasó a ser destino.

No viene de la capa `Game`: esa lógica no cambió. Es la misma familia que los objetos bloqueados a fin de carril.

## Arreglo propuesto, sin hacer

- Si un bloque del propio sector estorba en el camino, picarlo: es mineral que de todas formas hay que sacar.
- Todo desplazamiento sin avance durante N ticks (parámetro) cambia de plan y deja un aviso en el registro.

Se programa cuando estén unidos los parámetros, que tocan el mismo archivo. Esta corrida no sirve para comparar tiempos.
