# Parte 6: depósito

Fecha: 2026-12-24. Diseño; sin probar. Cubre la especificación §10 (sin mochilas todavía) y §11.

## Dónde está

- **En las pruebas, arriba**, al lado del área, con una escalera de mano hasta el piso (decisión del usuario, 2026-12-24).
- **En la realidad, abajo**, en el fondo del volumen (dicho por el usuario ese día). El worker bajará lleno y subirá vacío.
- En los dos casos hace falta un **hueco vertical fuera del área, con escalera en toda la altura**. Así Baritone sube y baja sin romper ni colocar nada, y no hay que alargarla en cada piso. En la realidad lo construye el usuario.

## Cuándo va

1. **Al terminar cada sector.** Son 1.280 bloques, unas 20 a 22 casillas de 36, y ya no queda nada en el suelo.
2. **Antes, si quedan 3 casillas libres o menos**, en cuanto la excavación pueda soltarse.

## Qué deja y qué conserva

Conserva el pico, las pociones, la comida y **64 de piedra** para parchar (cantidad provisional). Deja todo lo demás.

## Cómo deposita

1. Baritone lo lleva junto al cofre y lo abre.
2. Pasa los montones de uno en uno, con un clic cada 3 ticks: unos 7 por segundo, un ritmo de persona.
3. **Un montón cuenta como entregado cuando el servidor lo confirma**, no al hacer clic. Lo que vuelva al inventario se intenta otra vez.
4. Cierra, vuelve al punto de trabajo y sigue.
5. Si el juego se cierra a mitad, al volver termina de depositar lo que aún lleve encima.

## Orden de las pruebas

| Paso | Prueba | Debe cumplir |
|---|---|---|
| 1 | Cofre sin fondo: se vacía solo y cuenta lo recibido | Entregado + inventario = recogido, por tipo |
| 1 | Inventario casi lleno a mitad de un sector | Va antes de llenarse y no pierde nada en el suelo |
| 1 | El juego se cierra a mitad de un traspaso | Nada perdido ni contado dos veces |
| 2 | Varios cofres por categoría, uno se llena a mitad | Pasa al siguiente |
| 3 | Todos llenos | Para y avisa sin tirar nada; sigue cuando hay sitio |
| 4 | Varios workers en los mismos cofres | Nadie pierde nada si otro ocupa el hueco |
| 5 | Mochilas | Lo mismo |

## Por resolver

- **Subir activa la maldición del Abismo.** En la primera capa, al subir 10 bloques netos da 5 s de hambre (hipótesis de docs/03, sin probar en el juego). Con el depósito en el fondo, cada vuelta a los pisos altos la activaría. Hay que mirar el efecto en la capa del área.
- **Viajes largos en los primeros pisos:** hasta 147 bloques de escalera por trayecto. Hay que medir cuánto cuestan y si conviene un ascensor de agua para volver.
- Los cofres en el fondo no pueden ocupar bloques que haya que excavar en el último piso, o ese piso se termina aparte.
