# Parte 6: depósito

Fecha: 2026-12-24. Paso 1 **probado en el juego**: [resultados](resultados/2026-12-24-deposito.md). Cubre la especificación §10 (sin mochilas todavía) y §11.

## Dónde está

- **En las pruebas, arriba**, al lado del área (decisión del usuario, 2026-12-24), con una rampa de peldaños hasta el piso.
- **En la realidad, abajo**, en el fondo del volumen y **fuera de los límites del área** (usuario, 2026-12-24). Se llega por una rampa: ver [docs/09](09-maldicion-y-subida.md).
- **Uno solo y fijo para empezar.** Los depósitos temporales quedan como mejora: acortan el viaje, pero alguien tiene que llevar después lo guardado hasta el fondo. Se deciden cuando se mida cuánto cuesta un viaje. Como el depósito es una lista de posiciones, añadirlos no obliga a rehacer nada.
- **La escalera de mano queda descartada**: el servidor la prohíbe en las capas 1 a 3 y trepar gasta resistencia.
- La posición del cofre y el punto donde pararse son datos: cambiar el depósito de sitio no cambia el programa.

## Cuándo va

1. **Al terminar cada sector.** Son 1.280 bloques, unas 20 a 22 casillas de 36, y ya no queda nada en el suelo.
2. **Antes, si quedan 3 casillas libres o menos**, en cuanto la excavación pueda soltarse.

## Qué deja y qué conserva

Conserva el pico, las pociones, la comida y **64 de piedra** para parchar (cantidad provisional). Deja todo lo demás.

## Piedra sobrante

Con la cuota llena, la piedra que se recoge al pasar hay que sacarla del inventario. Aprobado por el usuario (2026-12-24):

1. **Primero, lo simple:** soltarla en una zona ya terminada, sin volver a recogerla. Desaparece sola a los 5 minutos.
2. **Después, destruirla con lava.** Propuesta: cada worker lleva un cubo. En el suelo del piso abre un hueco de un bloque, pone la lava, tira la piedra y recoge la lava. El hueco la contiene y el bloque picado es del piso siguiente. En el último piso no se hace: ese bloque ya está fuera del área.
   - Riesgos por probar: que el worker caiga dentro, que se queme algo valioso, que quede lava sin recoger y que el servidor no deje ponerla.
   - Solo se tira cuando no quedan objetos valiosos cerca, y el piso no se cierra con lava puesta.
3. **El cactus se descarta de momento:** necesita arena, no se puede poner sobre piedra y habría que moverlo en cada piso.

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

## Corridas del paso 1

Hechas el 2026-12-24, las 7 válidas. Desde `bench/`, de una en una:

1. `node src/team-cli.ts --ports=100 --workers=1 --prueba=rampa --rep=1`
2. `node src/team-cli.ts --ports=100 --workers=1 --deposito --rep=1`
3. `node src/team-cli.ts --ports=100 --workers=1 --deposito --prueba=lleno --rep=1`
4. `node src/team-cli.ts --ports=100 --workers=1 --deposito --prueba=deposito-corte --rep=1`
5. `node src/team-cli.ts --ports=100 --workers=1 --rep=1`
6. `node src/team-cli.ts --ports=100 --workers=1 --prueba=visita-corte --rep=1`
7. `node src/team-cli.ts --ports=100 --workers=2 --alto=7 --lento=W2:20 --rep=1`

## Por resolver

- **Traslados en equipo:** `safeX` mira la altura del jugador, así que en la superficie o en la rampa no sirve. Hay que resolverlo antes de usar el depósito con varios workers.

- **Subir activa la maldición del Abismo**, con efectos mortales desde la capa 4. Opciones y recomendación en [docs/09](09-maldicion-y-subida.md).
