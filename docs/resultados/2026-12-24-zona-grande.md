# Zona grande: objetos que esperan en el suelo

Fecha: 2026-12-24. Dos tandas: antes y después de corregir el controlador.

Cartridge con Orey 26.3, 245 ms, Haste II, carril de 3 × 5, una pasada de 32 × 64 × 5 (10.240 bloques). 3 corridas de 3 válidas, a la vez. Datos: `bench/runs/2026-12-24-13-51-G-cartridge-orey-x3`.
El inventario se vacía por RCON cada 20 s y se cuenta lo retirado. No simula el viaje al depósito.

## Antes de la corrección

| Corrida | Bloques/s | Soltados | Desaparecidos | En el suelo al terminar | Restos |
|---|---:|---:|---:|---:|---:|
| r1 | 16,11 | 10.331 | 11 | 0 | 0 |
| r2 | 16,93 | 10.453 | 11 | 11 | 0 |
| r3 | 16,82 | 10.320 | 18 (3 de hierro crudo) | 0 | 0 |

- **Se pierde entre el 0,1 y el 0,2 % de los objetos.** Casi todos quedan en los extremos de los carriles.
- La mitad de los objetos se recoge en 13 ticks o menos y el 95 % en 31 o menos: el problema son los pocos que quedan atrás.

Causas deducidas del código:

1. La edad se cuenta desde que el cliente ve el objeto, y empieza de cero si sale de la vista y vuelve.
2. Lo que está fuera de la vista (2 chunks en los clientes de prueba) no entra en el repaso final.
3. Se abandona un objeto tras 100 ticks de persecución, y cruzar 64 bloques lleva unos 230.

## Después de la corrección

6 corridas de 6 válidas, a la vez. Datos: `bench/runs/2026-12-24-15-10-G-cartridge-orey-x6`.

- **61.752 de 61.754 objetos recogidos**, 0 restos, entre 15,87 y 16,34 bloques/s (mediana 16,07; antes, 16,82).
- Los 2 que faltan quedaron arriba, a la altura del borde del terreno (y = 63), fuera del hueco. Solo puede pasar en una primera pasada al aire libre; el área real está rodeada de roca.
- La corrección cuesta cerca de un 4 % de ritmo.
- Los objetos más viejos se recogieron con hasta 4.196 ticks; desaparecen a los 6.000.

Decisión del usuario: sectores de 16 × 16 con limpieza al terminar cada uno. La corrección del controlador se mantiene, porque hará falta al ir al depósito o al huir.
