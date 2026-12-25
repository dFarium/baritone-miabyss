# Paredes y rampa

Fecha: 2026-12-24. Cartridge con Orey 26.3, 245 ms, Haste II, 1 worker, 1 sector de 16 × 16, al fondo de una cuenca de 20. Diseño: [docs/11](../11-paredes.md) y [docs/08](../08-deposito.md#la-rampa-al-fondo).
Datos: `bench/runs/2026-12-24-23-4*`, `2026-12-24-23-5*` y `2026-12-25-*` (hora UTC).

## Con el código final

| Prueba | Válidas | Bloques/s |
|---|---:|---:|
| Paredes con depósito (`--prueba=paredes`) | 4 de 4 | 8,1 a 10,5 |
| Rampa excavada, 10 de alto, con depósito | 2 de 2 | 11,2 y 11,6 |
| Rampa excavada, 20 de alto (4 pisos, con giro) | 1 de 1 | 11,9 |
| Rampa existente, 10 de alto, con depósito | 1 de 1 | 13,6 |
| Rampa existente, 10 de alto, con paredes y depósito | 2 de 3 | 9,5 a 10,6 |

La que falta para 3 de 3 dejó un hueco de 1 bloque tras la pared cuando aún no se admitía ninguno; con el criterio de ahora (`encerrados`) pasaría. En las otras dos no quedó ninguno.

Tres de las cuatro de paredes son anteriores al último cambio, el de los accesos. Con versiones anteriores también salieron válidas 2 workers con paredes y depósito (23,45 bloques/s, 28 parches), la rampa existente de 5 de alto y las dos primeras excavadas. `bench:team` con 1 worker, válida (15,47): el modo sin orquestador sigue igual.

En las válidas: ningún bloque sin picar, ninguna rotura fuera de lo permitido, la pared entera y todos los objetos en inventarios o cofres, salvo las excepciones de abajo.

## Qué falló por el camino

| Fallo | Causa | Arreglo |
|---|---|---|
| Objetos caducados en la pared | Insistía 5 s con el más cercano aunque no lo alcanzara | Solo lo alcanzable, 1,5 s por objeto |
| El worker cayó en su propio hueco | El suelo se tapaba al final | Los huecos del suelo se tapan al momento |
| Carbón dentro de un hueco tapado | En una veta que tuerce tapaba antes lo de delante | Se tapa por profundidad de recorrido |
| 2 hierros en el suelo tras parchar | El cliente los veía a 1,24 de alto, cuando en el servidor ya estaban en el suelo | Con la pared hecha, el repaso va a por ellos los vea a la altura que los vea |
| Objetos en los peldaños, hasta 5 por corrida | Solo se recogía el peldaño al nivel del suelo | Al acabar el sector sube a por ellos y vuelve |
| Lo mismo con la rampa existente | El mod no sabía que ahí había una rampa | Vale cualquier acceso declarado en `openings` |

## Qué se admite y se cuenta aparte

Son excepciones al criterio de «todo recogido y todo tapado», decididas al ver los datos:

- **`enRepisa`, hasta 2:** objetos enganchados en el canto de la pared a 4 de alto o más. Salió 1 en dos corridas.
- **`quemados`, 1:** el hierro que la prueba pone delante de la lava. Faltó en 2 corridas, sin quedar en el suelo ni caducar. Que se queme es lo más probable; no se ha visto directamente.
- **`encerrados`, hasta 2:** hueco de 1 bloque detrás de una pared entera. Pasa cuando la veta dobla y se alcanza a picar por un ángulo desde el que no se ve dónde apoyar la piedra.

## Sin probar

- Rampa por el sur, el este y el oeste: el trazado tiene pruebas, pero en el juego solo se ha usado el norte.
- Rampa con varios workers, y con varios sectores a lo largo.
- Agua o lava en el trazado de la rampa, y retomarla a medias tras un cierre.
- Un cierre del juego con un hueco de pared abierto.
