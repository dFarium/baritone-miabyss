# Depósito con varios cofres y varios workers

Fecha: 2026-12-24. Cartridge con Orey 26.3, 245 ms, Haste II, orquestador con EF Core. Un piso de 5 al fondo de una cuenca de 20; los cofres, dobles, en un nicho de la pared al nivel del suelo, con una puerta de 3 × 3 al sector 0,0. **Una corrida por prueba.** Diseño: [docs/08](../08-deposito.md).
Datos: `bench/runs/2026-12-24-23-*`.

| Prueba | Cofres por categoría | Resultado | Qué se comprobó |
|---|---:|---|---|
| 1 worker, 1 sector | 1 | Válida | Piedra en un cofre; carbón, hierro y grava en el otro |
| 1 worker, el primer cofre con 2 casillas libres | 2 | Válida | 128 en el primero y 964 en el segundo |
| 1 worker, todos los de piedra llenos | 1 | Válida | Esperó 20 s sin tirar nada; siguió al vaciarse uno |
| 2 workers, 2 sectores | 2 | Válida | Los dos con el cofre abierto a la vez durante 1 s |
| 4 workers, 8 sectores | 3 | Válida | 10.160 objetos; se llenaron dos cofres de piedra y siguieron en el tercero; 2 viajes por worker |
| `bench:team --deposito`, sin orquestador | 1 | **No válida** | Una piedra de 2.299 en el suelo |

En las cinco válidas, por tipo: soltado = inventarios + cofres, y lo anotado por el orquestador = lo que hay en los cofres. Ningún bloque sin picar ni rotura fuera del área.

- **La no válida no es del depósito:** esa prueba sigue en la superficie y la piedra saltó por encima del borde, a 448, 63, −1 ([mismo caso](2026-12-24-orquestado.md#la-piedra-perdida)). Lo entregado en sus dos viajes cuadra.
- **Las velocidades del informe no incluyen los viajes finales**, así que no miden el coste de depositar.

## Sin probar

- Que un worker se llene dentro de un pozo sin salida: en la de 4 workers siempre quedaron 11 casillas o más. **Si se llenan todos a la vez en pozos sin salida, nadie abre paso y se atascan.**
- El depósito a otra altura y con más de un piso: falta decidir la ruta real.
- La cuota de piedra: hoy se sigue depositando aunque se alcance.
- Una pausa a mitad de un traspaso deja sin anotar lo guardado en ese cofre.
