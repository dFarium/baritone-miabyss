# Base del worker: soltar la excavación y retomarla

Fecha: 2026-12-24. Cartridge con Orey 26.3, 245 ms, Haste II, un servidor local, un worker en 16 × 32 × 5 (2.560 bloques). **Una corrida por prueba, todas válidas.** Diseño: [docs/07](../07-base-worker.md).
Datos: `bench/runs/2026-12-24-16-*-equipo-cartridge-orey-x1*`. Comando: `node src/team-cli.ts --ports=100 --workers=1 --prueba=visita`.

| Prueba | Bloques/s | Objetos recogidos | Interrupción | Distancia al retomar |
|---|---:|---:|---:|---:|
| Sin interrupción | 15,95 | 2.568 de 2.568 | — | — |
| Pausa a mitad de un carril | 13,97 | 2.608 de 2.608 | 15,3 s | 0,22 |
| Visita a un punto lejano | 14,22 | 2.561 de 2.561 | 12,3 s | 0,08 |
| Cierre brusco del juego | 14,81 | 2.626 de 2.626 | 10,0 s | 0,10 |
| Pausa en pleno traslado | 13,01 | 2.563 de 2.563 | 22,8 s | 0,32 |
| Cierre del juego en pleno traslado | 14,41 | 2.606 de 2.606 | 14,1 s | 0,13 |

Los bloques/s incluyen la interrupción. En todas: 0 bloques sin picar y 0 roturas fuera del área.

- **Traslados con Baritone:** ida de 27,6 bloques y vuelta de 27,4, 5,1 s cada una, a unos 42 paquetes/s. El servidor no registró roturas durante los traslados ni bloques colocados.
- **Cierre en pleno traslado:** el juego murió a 11 bloques del punto de trabajo; al abrirse, Baritone volvió al punto guardado y la excavación siguió.
- **El equipo sigue funcionando** con la base nueva: 2 workers, pisos de 5 y 2, uno lento. 7.168 bloques, 0 restos, 0 roturas adelantadas y 7.212 de 7.212 objetos (`…-x2-h7`, la segunda de ese día).
- El archivo de estado falla al renombrarse 1 o 2 veces por corrida y se reintenta en el tick siguiente. Causa sin confirmar (¿OneDrive o el antivirus?).

## Sin probar

- **Traslados con vecinos:** Baritone no sabe evitar la franja de quien ya bajó de piso. Se resuelve al diseñar los viajes al depósito en equipo.
- La emergencia: todavía no hay ninguna tarea que la use.
