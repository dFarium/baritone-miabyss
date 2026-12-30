# Heurística por pesos: qué hacer en cada momento

Pedido por el usuario el 2026-12-30. Diseño; sin programar. Necesita los parámetros sin recompilar y el simulador con paridad ([docs/21](21-simulador.md)).

## Idea del usuario

El Haste es lo más valioso y una poción dura 3 minutos. **Mientras dura, picar va antes que cualquier otra cosa.** Cuando se acaba, se limpia, se recoge o se deja en el depósito. Los pesos se ajustan sin recompilar.

## Qué vale el Haste (cálculo)

Ticks por bloque con pico de netherita y Eficiencia V:

| Bloque | Con Haste II | Sin Haste |
|---|---|---|
| Piedra | 1 | 2 |
| Adoquín | 2 | 2 |
| Mineral en piedra; pizarra profunda | 2 | 3 |
| Mineral en pizarra profunda | 3 | 4 |

- Donde más rinde es en la piedra: el doble. En adoquín no sirve.
- Un tick de Haste gastado caminando equivale a perder un bloque de piedra. Caminar, recoger, parchar y depositar tardan lo mismo con o sin él.

## Cómo decide

En cada momento en que la actividad actual puede soltarse:

1. **Primero, lo obligatorio, que no se negocia con pesos:** seguridad, comida crítica, inventario sin sitio, piso completo antes de bajar, una actividad por tick.
2. **Después, puntaje de cada actividad posible:**

   `puntaje = peso × beneficio ÷ ticks estimados + urgencia − costo de cambiar`

3. Gana la de mayor puntaje.

| Término | Qué es |
|---|---|
| Peso | Uno por actividad y por situación: con Haste y sin Haste |
| Beneficio | Bloques o minerales que se consiguen |
| Ticks estimados | Camino más trabajo; el camino de vuelta también cuenta |
| Urgencia | Sube cerca de un límite: objetos que desaparecen a los 5 minutos, inventario casi lleno, Haste por acabarse |
| Costo de cambiar | Evita alternar entre dos actividades en ticks seguidos |

Actividades: picar, recoger, mineral de pared, parchar, cambiar de carril, guardar en mochila, depositar, beber y comer.

**La poción también es una decisión:** no se bebe solo porque se acabó, sino cuando empieza un tramo largo de picado. Así las tareas de limpieza se juntan en el rato sin Haste.

Cada decisión guarda las opciones, el puntaje de cada una y sus términos.

## Lo que hay que comprobar, no suponer

- **Aplazar no es gratis.** Recoger al paso casi no cuesta; volver después sí. Puede ganar una mezcla.
- Los objetos desaparecen a los 5 minutos: aplazar una poción entera (3 minutos) deja poco margen.
- Un sector dura cerca de minuto y medio (medido), así que una poción cubre casi dos: conviene decidir por bloques de dos sectores, no por sector.
- Con pociones de sobra puede rendir más tener Haste siempre. Con pociones escasas, juntar la limpieza. Por eso se mide en dos objetivos: **bloques por hora** y **bloques por poción**.

## Orden

1. Paridad del simulador y parámetros.
2. El orden actual escrito como un juego de pesos o como heurística con nombre, y que dé el mismo resultado: es la referencia.
3. Haste primero, con los pesos del usuario.
4. Barrido de pesos en muchas semillas; confirmar los mejores con semillas reservadas.
5. Confirmar en el juego.
