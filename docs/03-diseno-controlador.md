# Diseño del controlador propio

Fecha: 2026-12-23. Estado: **primer prototipo medido** ([resultados](resultados/2026-12-23-controlador-propio.md)). **Carril elegido: 3 de ancho × 5 de alto**, con recogida mientras rompe ([fase B](resultados/2026-12-24-fase-b.md)). Las secciones siguientes aún hablan de 3 × 3.
Etiquetas: **[H]** hecho leído en código o medido · **[U]** dato del usuario · **[C]** cálculo · **[?]** hipótesis por medir.

## 1. Lo que hay que excavar

Área de 128 × 128 y 147 de alto, piedra sólida sin huecos [U]: **2.408.448 bloques** [C].

| Recurso | Cálculo | Total |
|---|---|---:|
| Pasadas de 3 de alto | 147 / 3 | 49 exactas |
| Haste II, a 8,3 bloques/s (Baritone, dato parcial) | 80,6 h de worker, 180 s por poción | ≈ 1.610 pociones |
| Haste II, a 18 bloques/s (meta) | 37,2 h de worker | ≈ 745 pociones |
| Desgaste de picos de netherite | 2.031 usos × 4 por Irrompibilidad III | ≈ 296 picos completos, o su reparación |
| Shulkers si se guarda todo | 1.728 bloques por shulker | ≈ 1.394 |

Los tres últimos son consecuencias importantes:

- **Un controlador más rápido ahorra pociones**, no solo tiempo: menos de la mitad.
- **Reparación no basta por sí sola.** Con Toque de seda, ni la piedra ni los minerales dan experiencia. Ver la sección 9.
- **Guardar limita tanto como minar.** A 18 bloques/s, un worker llena 27 huecos en 96 s.

Un pico de diamante con Eficiencia V también rompe piedra al instante con Haste II: (8 + 26) × 1,4 / 45 = 1,058 por tick [C]. Dura 1.561 usos en vez de 2.031.

## 2. Idea central: carriles rectos

Baritone decide el clic antes de girar y pierde un tick por bloque [H]. En lugar de corregirlo por dentro, el trabajo se divide:

| Tramo | Quién lo hace |
|---|---|
| Dentro del carril: avanzar recto, girar y romper | Controlador propio |
| Ir al inicio del carril, cambiar de carril, bajar, volver al depósito | Baritone, por su API pública |

El suelo del carril es plano y conocido, así que avanzar recto no necesita buscar ruta. Los dos nunca actúan a la vez, lo que evita los conflictos de giro y de clic entre ambos.

**Sección del carril: 3 de ancho × 3 de alto [?].** Es la primera candidata, por tres motivos:

- Exige 9 bloques por metro: a 20 bloques/s son 2,2 m/s, por debajo de caminar (4,3).
- El jugador recoge objetos a unos 1,3 m de su centro. Las columnas laterales quedan a 1 m; con 5 de ancho las exteriores quedan a 2 m y sus objetos se perderían.
- 147 se divide exacto en 49 pasadas de 3.

La fase B lo contrasta con 1, 5 y 7. 128 no es múltiplo de 3, así que quedará un carril de 2.

## 3. Qué hace en cada tick

1. **Seguridad.** Si falta una condición (sección 5), deja de romper y de avanzar.
2. **Terminar lo empezado.** Si hay un bloque no instantáneo a medias, continúa con ese.
3. **Elegir** un bloque a la vista y al alcance, por este orden:
   1. reaparecidos o restos que están quedando atrás;
   2. los que impiden avanzar;
   3. el resto del frente, de arriba abajo.
4. **Girar y romper en el mismo tick**, como máximo un bloque.
5. **Avanzar** solo si nada pendiente va a quedar fuera de alcance.

El suelo del carril nunca es candidato: pertenece a la pasada siguiente.

**Picar de camino** (2026-12-29, [probado en el juego](resultados/2026-12-29-tiempos-del-worker.md)). Cuando camina sin ningún bloque propio al alcance (a por un objeto, de vuelta al eje, cambiando de carril o esperando a que algo se pose), pica bloques de los tramos que faltan de la misma pasada: solo piedra corriente que caiga de un golpe, el más cercano primero, con 10 rayos como mucho por tick y uno por tick. Apuntar mueve el giro, así que en esos ticks no corre. Lo que suelta se recoge al pasar por su tramo, salvo que esté por desaparecer.

## 4. Casos especiales

| Caso | Qué pasa | Respuesta |
|---|---|---|
| Aterrizaje | Cliente y servidor discrepan un tick [H] | No picar hasta llevar 2 ticks en el suelo. No saltar dentro del carril |
| Bloque que reaparece | El servidor rechazó la rotura | Vuelve a ser candidato con prioridad. Se comprueba tras recibir la confirmación |
| Veta de Orey | Reemplaza bloques vecinos, 3 % de las roturas [H] | Minarla entera. No es instantánea: 2 ticks por bloque |
| Veta en el suelo | Está en la pasada siguiente | No tocarla: se minará sola al bajar. Así no quedan huecos |
| Veta que entra en la pared exterior | Romperla obliga a parchar | No romper nada fuera del área. Registrar su posición para decidir después |
| Grava | Cae al quitarle el apoyo | Repasar la columna antes de avanzar |
| Fin del Haste | 0,778 por tick, deja de ser instantáneo [H] | Beber con margen antes de que acabe: tarda 1,85 s [H] |
| Desgaste del pico | Se rompería | Cambiar o parar con un margen fijo; nunca agotarlo |
| Inventario casi lleno | Se perderían objetos | Guardar en la mochila antes de seguir. **Parar si no hay sitio para minerales** |
| Herida o mob cerca | | Retirarse solo, sin combate (sección 8) |

## 5. Condiciones para romper

En el suelo, con el pico correcto, Haste II activo, sin pantalla abierta, dentro del área asignada, con hueco en el inventario y conectado al orquestador. Si el retraso de las confirmaciones se dispara, baja el ritmo.

## 6. Reparto entre workers

- **8 zonas de 32 × 64**, alineadas a chunks. Una pasada de zona son 6.144 bloques: unos 5,7 minutos a 18 bloques/s [C].
- **Las zonas vecinas no difieren en más de una pasada.** Un desnivel de 3 no hace daño; uno mayor sí. El orquestador no asigna la siguiente hasta que las vecinas terminen.
- Bajar una pasada son 3 bloques, sin daño de caída.
- La maldición de la primera capa se activa al subir 10 bloques netos y solo da 5 s de hambre [H]. No limita el minado; sí conviene llevar comida para las salidas.
- La configuración pública prohíbe escaleras de mano y enredaderas en la primera capa [H]: la salida necesita otro sistema.

- **Transiciones entre secciones del mapa: las hace el usuario.** Las secciones se sincronizan y Baritone falla ahí [U]. Cada zona lleva un límite de altura que el worker no cruza; al llegar, se detiene y avisa.

## 7. No perder materiales

La vez anterior hubo muchas pérdidas [U], así que se mide:

- **Recogidos / rotos** por carril, comparando inventario y roturas confirmadas.
- Si baja del umbral, el worker repasa el carril antes de cambiar.
- **Prioridad al guardar [U]:** minerales y objetos propios de la capa primero; piedra hasta una cuota configurable. Solo la piedra sobrante se puede descartar, nunca un mineral.
- **Capacidad:** una fila de 9 mochilas por worker [U] son 15.552 bloques, unos 14 minutos a 18 bloques/s si se guarda todo [C].
- Sin contar la piedra, se esperan unos 142.000 bloques de carbón, 82.000 de hierro y 82.000 de grava: cerca de 177 mochilas en total, o 2 a 3 viajes por worker [C, con las probabilidades públicas de Orey].
- Los objetos desaparecen a los 5 minutos en Minecraft normal: el repaso no puede quedar para el final de la pasada.

## 8. Mobs y retirada

Fuentes: configuración pública y código de geary-papermc v0.35.0-dev.44 [H]. No está probado en juego, ni se sabe si el servidor corre esa versión.

| Tipo | Condiciones |
|---|---|
| Terrestres hostiles (silkfang, mantoyer, woodcrier) | Suelo de piedra natural, roca, tierra o similar |
| Voladores (hammerbeak, cyatoria, splitjaw) | Hueco de al menos 7 de alto y 10 libres debajo |
| Todos | El punto se elige a 20–58 bloques del jugador en x y en z, y **a 20–30 en vertical, hacia arriba o hacia abajo**; nunca a menos de 20 de otro jugador |
| Tope | 4 terrestres y 4 voladores por jugador, contando todo lo que haya a 220 bloques |

Consecuencias:

- **Las antorchas no sirven**: ni las reglas de la capa ni el código de aparición miran la luz o la hora [H].
- **El riesgo depende del aire que haya encima.** El punto elegido debe caer en aire, y siempre está al menos 20 bloques por encima o por debajo. Bajo un techo de roca a menos de 20 bloques, y sin huecos debajo, no debería aparecer nada [?]. Al excavar de arriba abajo, empezaría hacia los 21 bloques de hueco, unas 7 pasadas de 3. Concuerda con lo que vio el usuario: aparecen al liberar cierta altura [U].
- Lo anterior falla si alguien está en alto, por ejemplo vigilando desde una cornisa: el punto se calcula desde cada jugador.
- **Los 8 workers juntos comparten el tope**: se esperan unos 4 terrestres y 4 voladores, no 32 de cada uno [C]. Splitjaw y el hammerbeak grande van en categorías aparte. Puede excederse un poco, porque el conteo se guarda 2 s.
- Los mobs de Minecraft normal están desactivados en la configuración pública [H].

**Opción por probar [?]:** dejar una losa de roca cada 18 bloques como máximo y quitarla al final. Mantendría a los workers bajo techo casi toda la excavación. A cambio, quitar las losas se haría ya con aire encima. Se decide con una prueba en el servidor propio, no antes.

Retirada automática, sin combate: al detectar un hostil cerca o recibir daño, el worker deja de romper, se aleja hacia un punto seguro y avisa. Vuelve cuando la zona lleva un tiempo despejada. En esa capa se conserva el inventario al morir [U], así que una muerte cuesta tiempo y no materiales. La lista de hostiles sale de `mining-probe`.

## 9. Economía desde cero

El servidor se reinicia en enero [U]: al empezar no habrá pociones, mochilas ni picos.

- **Las pociones deciden el arranque.** Sin Haste II la piedra no es instantánea. El controlador debe funcionar también sin Haste, más lento.
- **Reparación con lo minado [C].** Hacen falta unos 301.000 puntos de experiencia para reparar todo el desgaste.

| Fuente | Experiencia aproximada | Parte del desgaste |
|---|---:|---:|
| Minar el carbón con un segundo pico sin Toque de seda (1 de media) | 142.000 | 47 % |
| Fundir el hierro (0,7 por mineral) | 57.000 | 19 % |

  Son valores de Minecraft normal; el servidor puede cambiarlos. El resto saldría de mobs o de picos de repuesto. Los picos de diamante también rompen al instante y son más baratos.
- **El permiso del staff** debe seguir vigente para el mapa posterior al reinicio.

## 10. Cómo se decide si sirve

Se mide como cuarto controlador, `propio`, con el mismo runner, terreno y criterios de validez.

| Criterio | Meta propuesta |
|---|---|
| Bloques/s con Haste II y 245 ms | ≥ 15, y al menos 25 % más que `baritone-ajustado` |
| Restos en `sector` | 0 |
| Bloques rotos fuera del área | 0 |
| Objetos recogidos | ≥ 99 % |

## 11. Fuera de este documento

Depósito y transporte de shulkers, reparación de picos, turnos de pociones y coordinación entre workers. Son de las partes 6 en adelante y dependen de respuestas pendientes del usuario.
