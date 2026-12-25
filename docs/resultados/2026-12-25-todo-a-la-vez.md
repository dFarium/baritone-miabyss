# Todo a la vez: 4 workers con el depósito completo

Fecha: 2026-12-25. Cartridge con Orey 26.3, 8 sectores (4 × 2), piso de 5. Paredes, dos picos, cuotas de 1.500 + 1.500, compactado, lava, cuarto seguro, recambio, 20 pociones, comida y 4 mochilas por worker. Una corrida por fila, todas con el mismo montaje salvo el pan.

| Pasada | Pan | Bloques/s | Resultado |
|---|---|---|---|
| `22-48-11` | 32 | 22,43 | Descartada: atascos en la mesa, mineral sin compactar, hambre 5, 3 carbones en un hueco sellado |
| 2.ª | 128 | 29,49 | Descartada: hambre 5; dos workers sin pan |
| `23-17-55` | 320 | 31,38 | Descartada: hambre 5; tres workers sacaron 0 panes con el cofre lleno |
| `23-27-28` | 320 | 21,48 | Descartada por el criterio: 6 carbones de 1.474 en huecos sellados |
| `23-38-51` | 320 | 23,10 | **Válida**: todo recogido, hambre mínima 6, sin avisos de camino ni de cofres |

Datos en `bench/runs/2026-12-25-…-orq-x4-4x2-…-mochilas4`.

## Errores del mod, corregidos

- **Atasco en una esquina.** `Walker` tiene ocho direcciones; empujando de frente contra el canto de un bloque no resbala. Dos workers perdieron 60 s por intento. Ahora, tras 5 ticks sin avanzar, se corrige primero el otro eje (`core/Unstick.java`).
- **Reponer antes de descargar.** Con 3 o 4 casillas libres, las pociones las llenaban y el pan no cabía. Ahora se descarga, después se toma la comida y por último las pociones.
- **Dos workers a por el mismo montón.** Quien llegaba segundo abandonaba. Ahora vuelve a mirar el cofre, hasta dos veces. Igual con los picos.
- **Cofre dado por vacío sin verlo.** Un fallo de camino o de sitio ya no cuenta como vacío.

## Cambios en el criterio de la prueba

Hechos después de ver los resultados:

- Los viajes a por picos no cuentan contra las mochilas: no pueden evitarlos.
- Se tolera lo que quede dentro de los huecos sellados tras la pared, que ya se admitían (hasta 2). La pasada válida no tuvo ninguno.

## Para el depósito real

- Cada worker toma el montón entero, 64 panes. Para 8 workers: **al menos 512 panes** al empezar.
- Hasta 8 pociones por worker: 64 para la primera carga, y hay que reponer.
- El ritmo varía de 21 a 31 bloques/s según el reparto. En las dos últimas pasadas un worker se quedó sin pociones; en la 4.ª tardó 156 s en picar su último sector, frente a unos 75 s con prisa, y los demás lo esperaron.

## Límites

- Una sola pasada válida, y de un solo piso.
- El desatasco de la esquina se probó con una simulación y no reapareció en 4 pasadas; no consta que se haya activado en el juego.
