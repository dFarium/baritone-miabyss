# El mod conectado al orquestador, en el juego

Fecha: 2026-12-24. Cartridge 26.3, 245 ms, Haste II, un servidor local, orquestador real con un PostgreSQL temporal. Sectores de 16 × 16, pisos de 5. Diseño: [docs/12](../12-mod-y-orquestador.md).
Datos: `bench/runs/2026-12-24-20-*-orq-*`. **Una corrida por fila.**

| Prueba | Terreno | Resultado | Bloques/s |
|---|---|---|---:|
| 1 worker, 2 × 1 sectores | Superficie | Válida | 16,14 |
| 1 worker, 1 × 2 sectores | Superficie | Válida | 15,80 |
| 4 workers, 2 × 2, 7 de alto | Superficie | **No válida:** 1 piedra perdida de 6.395 | 46,31 |
| 1 worker, juego cerrado a mitad | Superficie | **Descartada:** fallo del montaje | — |
| 1 worker, juego cerrado a mitad | Superficie | Válida | 13,23 |
| 4 workers, 2 × 2, 7 de alto | Superficie | Válida | 50,84 |
| 4 workers, 2 × 2, 7 de alto | Cuenca de 20 | Válida | 44,72 |
| 1 worker, juego cerrado a mitad | Cuenca de 20 | Válida | 13,34 |
| 4 workers, 2 × 2, 7 de alto, **orquestador con EF Core** | Cuenca de 20 | Válida | 50,35 |
| 1 worker, **orquestador reiniciado** a mitad, con EF Core | Cuenca de 20 | Válida | 15,35 |

En las válidas: 0 bloques sin picar, 0 roturas fuera del área, 0 sin asignación vigente, 0 en un piso antes de cerrar el anterior y todos los objetos recogidos.

- **Cierre a mitad:** se mata el juego a los 127 s, en el segundo sector. El plazo vence, el sector se reparte otra vez y el worker lo termina. Las velocidades incluyen esa parada.
- **Reinicio del orquestador:** a los 127 s, con el juego abierto. El worker perdió la conexión, la recuperó y terminó con su misma asignación: 4 asignaciones, ninguna sin terminar.
- **Paquetes:** de 58 a 67 por segundo y worker.
- **Las velocidades de las dos últimas corridas en superficie y las dos primeras en la cuenca no sirven para comparar.** Durante parte de ellas se compilaba o probaba otro código en el mismo PC. La de 4 workers en la cuenca tuvo un tick de 300 ms en el servidor (p95 de 2,75 ms) y más espera de los workers; repetida con el PC libre y EF Core dio 50,35, con un máximo de 22 ms.

## Bajar a un piso ya abierto

Cuenca de 20, un piso de 5, orquestador con EF Core. Una corrida por fila, las dos válidas y con todos los objetos recogidos.

| Prueba | Bloques/s | Qué se comprobó |
|---|---:|---|
| Relevo: 2 workers, 2 × 1 | 13,40 | W1 muere a los 40 s; su plazo vence a los 55 s; W2, que esperaba arriba, cae dentro del sector a medias en 4 s y lo termina; W1 vuelve y hace el otro |
| 2 workers y 1 solo sector | 16,32 | W2 no recibe trabajo, cae al suelo cuando W1 excava debajo y no rompe nada |

- **La caída es de 5 bloques de una vez**, de y = 43 a y = 38. No se midió la vida.
- **W1 volvió, pero esperó a que W2 acabara:** quien está en un sector a medias no puede pasar al de al lado hasta que ese quede excavado. Es la regla de alcance de docs/12.

## La piedra perdida

- **Hecho:** al terminar quedaba una piedra en 476, 63, 32: sobre la superficie y un bloque fuera del área. Apareció en el mismo tick en que se rompió 476, 62, 31, bloque de la capa superior y del borde.
- **Causa:** saltó por encima del borde. Desde dentro del pozo no se alcanza.
- **Cambio (pedido del usuario):** el área de `bench:orq` está ahora al fondo de una cuenca, con 20 bloques de pared a ras de sus bordes, como en el pozo real.
- **En la excavación real** puede pasar solo donde la capa superior del área esté a ras del terreno.

## El cierre descartado

El runner vaciaba el inventario del jugador mientras estaba desconectado a propósito, y tomaba la respuesta por un error. Ahora se lo salta hasta que vuelve.

## Sin probar

- Un reinicio del orquestador que dure más de 3,5 s: el worker puede soltar el sector.
- Repasar un sector terminado entrando desde arriba, y seguir un pozo a medio abrir: usan el camino del relevo, pero ninguna corrida los provoca.
- Que los mensajes pendientes se entreguen tras el cierre: la corrida no lo comprueba aparte.
- Depósito dentro de una asignación. Las pruebas del depósito siguen en la superficie; en la cuenca hace falta resolver antes la subida.
