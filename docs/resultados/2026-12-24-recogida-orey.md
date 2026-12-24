# Recogida con Orey

Fecha: 2026-12-24. Minecraft 26.3, 245 ms, Haste II, carril de 3 × 5, una pasada de 17 × 17 × 5 (1.445 bloques) con inventario vacío.
12 corridas de 12 válidas, 6 por servidor, con 3 instancias. Datos: `bench/runs/2026-12-24-13-06-R-x3` y `bench/runs/2026-12-24-13-11-R-cartridge-orey-x3`.

Lo soltado lo cuenta el servidor cuando aparece cada objeto (`bench-probe`) y se compara con el inventario y con lo que sigue en el suelo.

| Servidor | Bloques/s (mediana, mín.–máx.) | Recogido | En el suelo | Restos |
|---|---:|---:|---:|---:|
| Paper | 16,29 (15,69–17,27) | 100 % | 0 | 0 |
| Cartridge + Orey | **15,35** (14,78–16,05) | 100 % | 0 | 0 |

Objetos con Orey, suma de las 6 corridas:

| Objeto | Soltados | Recogidos |
|---|---:|---:|
| Cobblestone | 7.852 | 7.852 |
| Carbón | 405 | 405 |
| Hierro crudo | 213 | 213 |
| Grava | 137 | 137 |

- **No se pierde nada**, tampoco la grava, que Orey entrega como objeto.
- Orey cuesta un 6 % de ritmo con recogida.
- Con recogida, el ritmo varía más entre corridas (10 % en Paper) que sin ella: depende de dónde caen los objetos. Las 3 corridas de la fase B (16,25–16,62) mostraban menos variación de la real.
- **15,35 bloques/s es la mejor estimación actual del caso real**: vetas, recogida, Cartridge y 245 ms.

## Límites

- La zona es pequeña: ningún objeto llega a los 3 minutos en el suelo y el inventario no se llena.
- Sin el plugin que compacta objetos en el servidor real.
- Pico sin Toque de seda, a diferencia del que usa el usuario: con él caerían piedra y bloques de mineral.
- El mineral de las paredes no se saca ni se parcha todavía.
