# Sesión manual en el servidor real (2026-12-23)

El usuario jugó a mano con `mining-probe` 0.1.0, que solo registra. Duró 1,6 minutos, con unos 20 s de minado con Haste II y 7 s sin Haste. Es **una sola sesión corta**: sirve para orientar, no como benchmark.

## Servidor

- Marca `Cartridge (Velocity)` y paquete de datos `minecraft:core@1.21.11`: **el servidor de juego está en 1.21.11**. El 26.3 que se ve al consultarlo es del proxy.
- 20,0 TPS estimados. Distancia de visión 8, de simulación 6.
- Sin atributos de minado alterados: velocidad de rotura y alcance (4,5) son los de vanilla.

## Parpadeo

- 266 bloques de stone rotos en pantalla: **ninguno volvió a verse como stone**.
- 2 posiciones reaparecieron como carbón, unos 300 ms después de romperlas. Una veta había crecido ahí antes de que el servidor procesara la rotura.
- En las 269 roturas comparables, la actualización del bloque llegó siempre antes que la confirmación: la causa A no ocurrió.
- El usuario tampoco vio parpadeo y cree que era un recuerdo antiguo. **Se da por cerrado**; el benchmark seguirá contando reapariciones por si vuelve.

## Ritmo

| | Medido |
|---|---|
| Con Haste II, botón pulsado | 12,6 bloques/s de media en 19,8 s; el mejor segundo, 20 |
| Equivalente por poción de 180 s | ≈ 2.270 bloques (extrapolación) |
| Sin Haste | un bloque cada 0,3 a 0,5 s: 100 ms de rotura más el retardo |
| Confirmación | 264 ms de mediana, 313 en el p95 |

El 63 % de los ticks con Haste II rompió un bloque. El resto se fue sobre todo en apuntar a un hueco (30 %), y no en esperar al servidor. **La latencia no limitó el ritmo: lo limitó el apuntado.**

## Minerales

- 8 premios en 266 bloques (3,0 %) y 24 bloques de mineral (0,09 por bloque). La configuración pública de Orey para la capa uno da 3 % y 0,10.
- El texto del aviso es el de Orey. Es muy probable que producción use Orey con esa tabla.
- La veta puede nacer en el volumen que ya se está rompiendo y tapar roturas previstas: 2 de unas 250.

## Mochilas

- Clic derecho en la mochila del inventario: se abrió en 0,31 s como `shulker_box`, título "Shulker Pack".
- Tras cada movimiento, el servidor reenvía el contenido completo en unos 0,28 s. Esa es la señal para confirmar cada operación.
- El título es siempre el mismo si la mochila no tiene nombre: hay que ponerles nombre para distinguirlas.
- Con la mochila en la mano y mirando un bloque también se abre, pero el cliente dibuja un shulker colocado durante 0,3 s.

## Pociones

- La poción es `mineinabyss:haste_potion_upgraded`. Desde que se empieza a beber hasta tener Haste II pasan 1,85 s.
- El identificador `geary:prefabs` viaja en los datos del objeto: permite reconocer objetos sin depender del nombre.

## Mobs

**Cómo se ven.** El servidor no envía la entidad real del mob. El cliente recibe:

- Un `area_effect_cloud` invisible que sostiene las piezas.
- Piezas `item_display` con modelo `modelengine:<mob>/<parte>`. **Ese nombre identifica al mob.**
- Entidades `interaction`, que son las zonas golpeables.

No se ven su vida, su nombre ni su tipo base. Un detector basado en tipos vanilla no vería ninguno.

| Mob visto | Configuración pública | En la sesión |
|---|---|---|
| `mantoyer` | Hostil, ataca a jugadores | Golpeó |
| `silkfang` | Hostil, ataca a jugadores | Golpeó y envenenó 7 s, dos veces |
| `cyatoria` | Hostil, volador, ataca a jugadores | Cerca, sin daño registrado |
| `praying_skeleton_*` | Sin ataque (daño 0) | Decorativo |

- El atacante llega con un id que el cliente nunca vio. En los tres atacantes de la sesión, el id siguiente era una zona golpeable de ese mob, así que sirve para atribuir el golpe [?].
- La versión 0.1.0 no registró si el usuario golpeó primero ni las distancias; la 0.1.1 sí.

## Consecuencias para los workers

1. Apuntar bien importa más que la latencia: el objetivo es que cada tick encuentre un bloque.
2. El ThreatMonitor debe leer los modelos `modelengine:` y tratar los desconocidos como peligrosos. La lista de hostiles puede salir de la configuración pública.
3. No confiar en la predicción cerca de una veta: comprobar el estado real antes de dar un sector por limpio.
