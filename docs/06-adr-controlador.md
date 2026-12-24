# ADR 1: controlador y reparto del trabajo

Fecha: 2026-12-24. Estado: **aprobado por el usuario** el 2026-12-24.

## Decisión

1. **Mina el controlador propio.** Baritone queda solo para ir de un sitio a otro, por ejemplo al depósito.
2. **Carril de 3 × 5**, en pasadas de 5 de alto. Los 147 del área son 29 pasadas de 5 y una de 2.
3. **Sectores de 16 × 16** (un chunk): 64 por piso. Los carriles de cada uno son de 4 + 3 + 3 + 3 + 3.
4. **8 workers**, con 8 sectores vecinos cada uno por piso.
5. **Nadie baja hasta que el piso completo esté despejado, recogido y verificado** (regla del usuario).
6. **Las vetas de Orey se quedan activadas** y se pican al aparecer (decisión del usuario).

## Por qué

| Pregunta | Dato medido | Fuente |
|---|---|---|
| ¿Baritone o propio? | 8,29 frente a 18,91 bloques/s en piedra, con Haste II y 245 ms. La regla del diseño pedía controlador propio por debajo de 10 | [Fase A](resultados/2026-12-23-fase-a.md), [fase B](resultados/2026-12-24-fase-b.md) |
| ¿Qué ancho? | De 3 a 7 rinden casi igual. Con 3 quedan sueltos menos objetos (11 % frente a 30 % con 5) | [Fase B](resultados/2026-12-24-fase-b.md) |
| ¿Afecta Cartridge? | No: 18,91, igual que Paper y vanilla | [Fase D](resultados/2026-12-24-fase-d.md) |
| ¿Afecta la conexión? | No entre 100 y 350 ms. Con ±60 ms se rechazan más minerales, cerca de un 3 % de ritmo | [Fase C](resultados/2026-12-24-fase-c.md) |
| ¿Se pierden objetos? | No en equipo: 61.839 de 61.839 | [Equipo](resultados/2026-12-24-equipo.md) |
| ¿Trabajan bien 8 a la vez? | 115 bloques/s sumados, 0 restos, 0 roturas en franja ajena, 20 TPS | [Equipo](resultados/2026-12-24-equipo.md) |

El sector de 16 × 16 rinde cerca de un 10 % menos que uno de 32 × 64 (14,4–15,0 frente a 16,1 bloques/s por worker). Se acepta porque los objetos esperan poco en el suelo, cabe en un inventario y, si un worker cae, se repite poco trabajo.

## Cuánto costaría el área

Área de 2.408.448 bloques. **Cálculo** a partir del ritmo medido con 8 workers y 3 pasadas (114,92 bloques/s).

| Recurso | Estimación |
|---|---:|
| Tiempo minando | 5,8 h con 8 workers (47 h de worker) |
| Cierre de cada piso (unos 15 s por 30 pisos; estimado) | 8 min |
| Pociones de Haste II de 3 minutos | 931 |
| Picos de netherite con Irrompibilidad III, sin repararlos | 296 |
| Objetos recogidos | 2,42 millones |
| De ellos: carbón / hierro crudo / grava | 124.000 / 81.000 / 83.000 |

**No incluye** viajes al depósito, beber pociones, cambiar de pico, parchar paredes ni huir de mobs. El tiempo real será mayor; se medirá en la parte 6.

## Consecuencias

- Hay que programar y mantener lo que Baritone ya hacía, y revisarlo con cada versión de Minecraft.
- Hace falta un coordinador que cierre los pisos. Un worker caído **detiene a todos** al final del piso: su trabajo debe poder pasar a otro.
- El último en terminar marca el ritmo. Repartir los sectores sueltos entre los que acaban antes reduce la espera; se decide en la parte 7.
- Los 8 envían unos 550 paquetes por segundo desde la misma conexión, unos 69 cada uno. El usuario minando a mano envió 77 en una muestra corta.

## Lo que falta comprobar

- Qué hacer si un piso no queda limpio: hoy la corrida se detiene; debe volver a limpiarlo sola. El cierre con un worker lento y el piso de 2 de alto ya funcionan (`docs/resultados/2026-12-24-equipo.md`).
- Pico con Toque de seda, como el del usuario: cambian los objetos que caen.
- El plugin que compacta objetos en el servidor real.
- Mobs, otros jugadores y las condiciones del staff.

## Alternativas descartadas

- **Baritone ajustado:** menos de la mitad del ritmo, y más paquetes por bloque.
- **Carriles de 5 o 7 de ancho:** el mismo ritmo, con más objetos fuera de alcance.
- **Sectores de 32 × 64:** más rápidos, pero los objetos esperan minutos en el suelo y no caben en un inventario.
- **Hasta una pasada de diferencia entre vecinos:** funcionó, pero deja desniveles entre workers. La sustituye la regla del piso completo.
