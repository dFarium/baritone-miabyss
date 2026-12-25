# Compactado de minerales

Fecha: 2026-12-25. Cartridge con Orey 26.3, 245 ms, Haste II, dos picos por worker, mesa de trabajo junto a los cofres. **Una corrida por prueba, las 3 válidas.** Diseño: [docs/14](../14-herramientas.md).

| Prueba | Compactado (unidades) | Suelto en los cofres | Bloques/s | Datos (`bench/runs/`) |
|---|---:|---:|---:|---|
| 1 worker, 2 sectores, estación de lava | 495 | 15 | 13,54 | `2026-12-25-18-32-21-…` |
| 2 workers, 4 sectores | 846 | 31 | 26,30 | `2026-12-25-18-37-10-…` |
| 1 worker, rampa excavada, alto 10 | 684 | 39 | 11,44 | `2026-12-25-18-42-10-…` |

- Nada perdido: contando cada bloque como 9 unidades, lo soltado cuadra con lo guardado, por material.
- Cerca del 95 % del carbón y el hierro queda en bloques. Todos los viajes compactaron, y la mesa no falló ninguna vez.
- 1 `coal_ore` entero en dos de las corridas, dentro de lo tolerado ([dos picos](2026-12-25-dos-picos.md)). También queda probada la rampa con dos picos.

## Sin probar

- Que la mesa falle: sin camino, tapada, sin receta o sin casilla libre. En todos los casos debería guardar suelto y seguir.
- El juego cerrado de golpe con material en la cuadrícula: el servidor lo suelta al suelo junto a la mesa (leído en el código). Son pocos ticks por viaje y no se recoge solo.
- Más de 2 workers en la misma mesa, y materiales distintos de carbón y hierro.
