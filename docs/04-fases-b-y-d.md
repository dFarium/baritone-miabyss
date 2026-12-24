# Preparación de las fases B y D

Fecha: 2026-12-23. Estado: fases B y D medidas ([B](resultados/2026-12-24-fase-b.md), [D](resultados/2026-12-24-fase-d.md)). Concreta lo que [02-diseno-benchmark.md](02-diseno-benchmark.md) dejó abierto.

## Fase B: patrones (245 ms, Haste II)

El diseño pide usar "el mejor controlador". Si la fase A lleva al controlador propio, la fase B se hace con él, después de su primer prototipo.

| Prueba | Qué cambia | Qué decide |
|---|---|---|
| Anchos 1, 3, 5 y 7 | Sección del carril, siempre 3 de alto | Bloques/s y ticks perdidos avanzando |
| Recogida, con 3 y 5 de ancho | `block_drops` activado | Porcentaje recogido y coste en bloques/s |
| `sector` | 16 × 16 × 3 completo | Restos y tiempo hasta limpiar todo |
| `mineral` | 9 % de mineral | Coste de los bloques no instantáneos |

**Cambio respecto al diseño:** la recogida se prueba con dos anchos en vez de uno. El motivo es que el ancho más rápido puede dejar objetos fuera de alcance, y no perder materiales es ahora un requisito del usuario.

Para la recogida, el inventario empieza vacío y la ventana termina antes de llenarse. Se usa `merge-radius` 0,5, el valor por defecto de Paper; el del servidor real no está publicado.

## Fase D: servidores (26.3, 245 ms)

| Variante | Piezas |
|---|---|
| Vanilla | Servidor oficial 26.3, sin plugin; cuenta el mundo |
| Cartridge | v26.3-73 |
| Cartridge + Orey | Más Idofront 2.0.2-dev.24, Geary 0.35.0-dev.44 y Orey 1.0.0 |

- Las vetas públicas están definidas por capa, y sin DeeperWorld y MineInAbyss no actúan. [orey.yml](../bench/config/orey.yml) asigna las de la primera capa al mundo de pruebas.
- Las vetas se cuentan en las propias corridas: cerca del 3 % de las roturas, como en la sesión real. `/orey inspect` y `/orey simulate` exigen un jugador y no sirven por RCON.
- Con Orey, las posiciones con mineral se rompen dos veces. La comparación entre plugin y mundo ya cuenta posiciones únicas.

La recogida con Orey está medida: [resultados](resultados/2026-12-24-recogida-orey.md).
