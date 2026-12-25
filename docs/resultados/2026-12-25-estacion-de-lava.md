# Cuota de piedra y estación de lava

Fecha: 2026-12-25. Diseño: [docs/08](../08-deposito.md). Pruebas en el servidor local, con cuotas pequeñas; un cofre doble por categoría y una estación.

**Conclusión:** la piedra que pasa de la cuota se destruye, no se quema nada más y nadie pierde objetos por ello, con 1 y con 4 workers.

| Prueba | Resultado | Guardada | Destruida | Bloques/s |
|---|---|---:|---:|---:|
| 1 worker, 2 × 1 sectores, cuota 256 | Válida | 1.042 | 1.171 | 13,7 |
| 1 worker, 1 × 1, cofres de piedra ya llenos | Válida | 0 | 1.070 | 15,9 |
| 4 workers, 2 × 2, cuota 1.000 | Válida | 3.456 | 825 | 58,5 |
| 4 workers, 2 × 2, 10 de alto, rampa excavada, paredes, cuota 2.000 | **Descartada** (antes del arreglo) | 3.456 | 5.313 | 33,2 |
| La misma, con el código final | 2 de 2 válidas | 3.213 y 3.345 | 5.491 y 5.541 | 34,2 y 37,0 |
| Regresión: 1 worker sin orquestador | Válida | | | 15,7 |

Lo destruido lo cuenta el servidor (`bench-probe`), no el cliente. Con el código final se tiraron 179 montones y se quemaron 179. La regresión se hizo antes del arreglo de los turnos, que solo toca la estación.

## Lo que salió mal en la corrida descartada

1. **Un hierro de 317 quedó en un hueco dentro de la pared**, detrás de una veta que dobla. Es el límite ya conocido de las paredes, ajeno a la lava, y puede volver a salir.
2. **Dos workers a la vez en la estación.** Se empujaban: 3 montones cayeron sobre el bloque de delante y volvieron al inventario, y un worker dio la estación por no disponible y avisó al operador sin motivo. A los 15 s lo reintentó y terminó. Ahora espera turno a unos pasos (15 s como mucho, por si quien la ocupa se quedó ahí sin trabajo) y no tira si lo están moviendo. En las dos repeticiones hubo esperas de turno y ningún aviso.

## La cuota se puede pasar

Se mira entre visita y visita: quien ya está ante el cofre deja toda la piedra que lleva, y con varios workers pasa varias veces. El tope real es el espacio de los cofres. Con 10 cofres dobles, que es justo la cuota, no se guarda de más.

## Sin probar

- Más de 4 workers con una estación.
- Que la estación deje de servir en marcha (sin lava o tapada) y que el juego se cierre a mitad de tirar.
- Si la lava prende cofres cercanos: la distancia de 4 sale de las reglas del juego.
- Que el servidor real permita la lava.
