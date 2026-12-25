# Recambio de picos

Fecha: 2026-12-25. Cartridge con Orey 26.3, 245 ms, Haste II, 1 worker con dos picos de netherite con Irrompibilidad III, ya gastados al empezar. **Una corrida por prueba, las 3 válidas.** Diseño: [docs/14](../14-herramientas.md).

| Prueba | Cambios | Durabilidad mínima | Bloques/s | Datos (`bench/runs/`) |
|---|---:|---:|---:|---|
| Recambio a mitad de sector | 2 | 7,98 % | 14,35 | `2026-12-25-19-08-08-…` |
| Cofre sin picos buenos, repuestos a los 20 s | 2 | 4,87 % | 9,96 | `2026-12-25-19-10-57-…` |
| Rampa excavada, compactado, 2 sectores, alto 10 | 2 | 7,98 % | 10,82 | `2026-12-25-19-14-23-…` |

- Ningún pico roto ni perdido, y los dañados que se pusieron de trampa en el cofre siguieron ahí.
- Sin recambio, siguió con el pico que le quedaba, esperó sin romper nada y continuó solo al reponer el cofre.
- El mínimo de 4,87 % baja del 5 % por la latencia: el servidor cuenta roturas que el cliente aún no ve.

Dos corridas anteriores se descartaron por un error del banco: `data get` recorta los datos anidados y no reconocía los picos. El worker había hecho lo mismo en ellas.

## Sin probar en el juego

- El cambio preventivo al 25 % estando ya en el depósito (solo pruebas unitarias).
- Quedarse sin pico en un pozo sin salida o a mitad de la rampa, varios workers en el mismo cofre y un cofre `tools` lleno.
