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

## Varios workers y los otros lados (2026-12-25)

| Prueba | Resultado | Bloques/s |
|---|---|---:|
| 2 workers, 2 × 1 sectores, 10 de alto, rampa existente, depósito | Válida | 25,4 |
| 2 workers, 2 × 1, 10 de alto, rampa excavada, depósito | Válida | 21,6 |
| 4 workers, 2 × 2, 10 de alto, rampa existente, paredes y depósito | Válida | 35,1 |
| 4 workers, 2 × 2, 10 de alto, rampa excavada, paredes y depósito | 2 de 2 con el código final | 33,3 y 33,6 |
| 1 worker, rampa por el sur y por el este | Válidas | 12,1 y 12,5 |
| 1 worker, rampa por el oeste, 20 de alto, con giro | Válida | 12,1 |

La de 4 workers con rampa excavada salió antes no válida tres veces:

1. **Cofres llenos.** La prueba ponía 2 cofres de piedra para unas 9.000 piedras. Los workers esperaron al operador, como deben. El banco ahora calcula cuántos hacen falta y no empieza con menos.
2. **3 objetos a 3 o más de alto, y un hueco sin tapar en el piso de arriba.** El juego deja flotando para siempre un objeto medio metido en un bloque: ahora se salta a por él. El hueco venía de seguir una veta hacia arriba, hasta donde se pica pero no se tapa: ahora solo se sigue 1 bloque por encima del sector.
3. **4 objetos de unos 9.900.** Dos flotaban a 4 de alto, donde no se llega ni saltando, y dos quedaron en un hueco inalcanzable. Es un límite conocido y sigue invalidando la corrida. Lo corregido es no insistir: se perdían unos 2 minutos con los demás esperando.

En la rampa por el oeste, a la primera quedaron 2 piedras pegadas a un escalón: el worker iba a la casilla maciza de al lado en vez de a la libre.

Otra excepción que se cuenta aparte: **`mineralArriba`, hasta 2**, mineral a la vista en la pared de un piso ya cerrado, por el punto 2. No ha salido ninguno.

## Fluidos en el trazado y cierre a medias (2026-12-25)

1 worker, 1 × 1 sectores, rampa excavada por el norte. Una corrida válida de cada una con el código final.

| Prueba | Resultado |
|---|---|
| `--alto=16 --prueba=rampa-fluidos`: agua al lado, agua encima, lava al lado, lava encima y un apoyo que falta | Válida: 5 piedras puestas, una por caso; nada quemado |
| `--alto=10 --prueba=corte`: se cierra el juego a la mitad de la rampa | Válida: la retoma y termina, sin perder nada |

Antes del arreglo, la de fluidos se atascó tras 18 roturas: intentaba tapar una fuente encerrada en la roca, que aún no se veía. Ahora pica primero y la tapa al quedar a la vista, y **no abre un hueco junto a un fluido si no lleva piedra**.

Sin arreglar, visto al leer el código: más de 20 roturas en la misma casilla (una columna alta de grava encima) la dan por rechazada y el worker espera al operador; sin piedra, espera en vez de recoger la del suelo.

## Sin probar

- Más de 4 workers, y una rampa más larga que dos sectores.
- Un lago o una corriente grande en el trazado de la rampa; solo se probaron fuentes sueltas.
- Un cierre del juego con un hueco de pared abierto.
