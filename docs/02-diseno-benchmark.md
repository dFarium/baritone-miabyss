# Parte 1: diseño del benchmark

Fecha: 2026-12-23. Estado: **aprobado por el usuario**, incluida la regla de decisión.
Etiquetas: **[H]** hecho leído en código · **[C]** cálculo · **[?]** hipótesis. No hay resultados todavía.

## 1. Qué decide este benchmark

| # | Pregunta | Decisión que depende de ella |
|---|---|---|
| P1 | ¿Cuántos bloques por segundo logra Baritone con Haste II? | Usar Baritone tal cual o escribir un controlador propio |
| P2 | ¿Cuánto rendimiento quitan 245 ms de latencia? | Si vale la pena optimizar para la latencia |
| P3 | ¿Qué causa el parpadeo y cuesta bloques reales? | Ignorarlo o tratarlo en el controlador |
| P4 | ¿Qué ancho de pasada rinde más? | Patrón de excavación y tamaño de sector |
| P5 | ¿Cuánto rinde una poción de verdad? | Cuántos workers y pociones hacen falta |

## 2. Qué esperamos y por qué

**Baritone podría quedarse cerca de 10 bloques/s [?].** `BuilderProcess` elige un bloque y pide el giro; solo hace clic si ya apunta a él [H]. El giro se aplica después, dentro del mismo tick [H]. Cambiar de objetivo costaría entonces dos ticks por bloque: 20 / 2 = 10 [C].

**El ancho de pasada también limita [C].** Con 3 bloques de alto y ancho `w`, avanzar un metro exige romper `3w` bloques. A 20 bloques/s:

| Ancho | Bloques por metro | Velocidad necesaria | ¿Alcanza caminando (4,3 m/s)? |
|---:|---:|---:|---|
| 1 | 3 | 6,7 m/s | No, ni corriendo (5,6 m/s): tope ≈ 17 bloques/s |
| 3 | 9 | 2,2 m/s | Sí |
| 5 | 15 | 1,3 m/s | Sí |
| 7 | 21 | 1,0 m/s | Sí, pero las esquinas quedan cerca del alcance máximo (4,5) |

**El parpadeo tiene tres explicaciones candidatas [?]**, que se distinguen por el orden de los eventos en cada posición:

| Causa | Huella en el registro | ¿Cuesta rendimiento? |
|---|---|---|
| A. La confirmación llega antes que la actualización | predicho aire → confirmación → se ve stone → actualización a aire; el servidor registra una sola rotura | No, es visual |
| B. El servidor no aceptó la rotura instantánea | se ve stone y hay un segundo intento, o la rotura del servidor llega tarde | Sí |
| C. Orey puso mineral en ese lugar | actualización a un bloque de mineral | Sí, hay que volver a minar |

En Paper la confirmación no se envía al romper: se acumula y sale aparte [H]. Por eso A es posible, aunque falta verificar el orden real.

## 3. Montaje

```
Cliente Fabric 26.3 ──► Toxiproxy (latencia, jitter) ──► Servidor Paper 26.3
 ├ Baritone v1.20.0                                        ├ plugin bench-probe
 └ mod bench-client                                        └ RCON ◄── runner
```

| Pieza | Función |
|---|---|
| `bench-client` (mod Fabric) | Registra eventos y ejecuta el controlador del escenario |
| `bench-probe` (plugin Paper) | Registra cada rotura vista por el servidor, con su tick, y los MSPT |
| `runner` | Prepara el terreno por RCON, configura la latencia, lanza la corrida y valida el resultado |

- Versiones fijas: Minecraft 26.3, Paper build 278, Baritone v1.20.0, JDK 25, Toxiproxy v2.13.0. El manifiesto guarda el hash de cada jar.
- Servidor en `127.0.0.1` y sin autenticación. `bench-client` se niega a actuar fuera de localhost.
- Como máximo una rotura por tick, igual que el juego normal. No se prueban ráfagas de paquetes.
- Toxiproxy aplica la latencia en cada sentido, así que 245 ms se reparten en 122 + 123.
- Toxiproxy conserva el orden, así que el jitter también sube la media. **Se informa siempre el RTT medido**, no el configurado.

### Terreno

| Terreno | Contenido | Uso |
|---|---|---|
| `piedra` | 48 × 48 × 3 de stone (6.912 bloques) sobre más stone | Medir sin quedarse sin bloques: el máximo teórico es 3.600 |
| `sector` | 16 × 16 × 3 de stone (768 bloques) | Tiempo hasta limpiar **todo**, incluidos los restos |
| `mineral` | Igual que `piedra`, con 9 % de mineral en vetas, semilla fija | Coste de los bloques no instantáneos |

El 9 % sale de las tablas públicas de la primera capa: 0,10 bloques de mineral por bloque natural [C].

### Condiciones fijas

- Pico de netherite, Eficiencia V, irrompible, en la mano desde el inicio.
- Haste II por comando durante 180 s. Beber la poción se mide aparte, en la parte 6.
- Sin mobs, de día, sin clima, saciedad completa y sin caída de objetos, para aislar el minado.
- El coste de recoger objetos se mide en una prueba propia de la fase B.

## 4. Controladores

| Id | Descripción | Para qué |
|---|---|---|
| `rafaga` | Desde un punto fijo, rompe los bloques alcanzables, uno por tick, con el giro ya calculado; repite en otro punto | Techo real de cliente + red + servidor, sin caminar |
| `baritone-base` | `clearArea` con la configuración por defecto | Línea base |
| `baritone-ajustado` | `clearArea` con `buildInLayers`, `layerOrder` descendente, `layerHeight` 3 y `blockBreakSpeed` 1 | Lo mejor de Baritone sin escribir código |
| `propio` | Controlador nuevo como `IBaritoneProcess` | Solo si la decisión de la sección 8 lo pide |

El minado manual no entra en la comparación porque no es repetible. Si quieres, puedes grabar una sesión tuya como referencia.

## 5. Métricas

**Principal: bloques despejados por segundo**, contando posiciones que pasan a aire en el servidor dentro de la ventana, dividido por su duración real. El conteo del plugin se contrasta con un recuento del volumen al terminar.

| Métrica | Definición |
|---|---|
| Bloques por poción | Bloques despejados en los 180 s de Haste II |
| Reparto de ticks | Cada tick en una categoría: rompe, apunta, avanza, espera por retardo, sin objetivo |
| Reintentos | Posiciones con más de un intento / total |
| Predicciones revertidas | Posiciones que el cliente vio volver a sólido / total |
| Duración del parpadeo | p50 y p95, en ms, por causa A, B o C |
| Latencia de confirmación | p50 y p95 desde la acción hasta su confirmación |
| Bloques sueltos | Restos tras la primera pasada en `sector` |

El reparto de ticks es la más útil para decidir: dice **dónde** se pierde el tiempo.

## 6. Escenarios

Tres repeticiones de cada uno. Los que usan Haste II con Baritone duran 180 s; el resto, 60 s, porque su ritmo es estable y no dependen de la poción.

| Fase | Escenarios | Corridas | Duración |
|---|---|---:|---:|
| **A. Base** (Paper, `piedra`) | `rafaga` con Haste II; `baritone-base` y `baritone-ajustado` con y sin Haste II; todo a 0 y 245 ms | 30 | ≈ 65 min |
| **B. Patrones** (245 ms) | Anchos 1, 3, 5 y 7 con el mejor controlador; además `sector`, `mineral` y caída de objetos | 21 | ≈ 70 min |
| **C. Red** | 100 ms, 350 ms, 245 ± 20 ms, 245 ± 60 ms | 12 | ≈ 40 min |
| **D. Servidores** (245 ms) | Vanilla, Cartridge, Cartridge + Orey | 9 | ≈ 30 min |

Las duraciones son tiempo de máquina desatendido, con unos 20 s de preparación por corrida [C].

- Cada fase arranca con una pasada de 20 s por escenario, para detectar fallos antes de la tanda completa.
- El orden es aleatorio con semilla registrada, para que el calentamiento del equipo no favorezca a nadie.
- Las corridas iban de una en una, por si competían por la CPU. **Cambio del 2026-12-23:** `npm run bench:par` usa 4 instancias; en 4 escenarios dio lo mismo que una sola (diferencia menor del 0,2 %).
- En la fase D, vanilla no admite el plugin; ahí la verdad es el recuento del volumen. Orey necesita Idofront y Geary.

## 7. Validez y análisis

Una corrida se descarta, y se repite, si ocurre algo de esto:

- El servidor baja de 19,8 TPS o su p95 de MSPT supera 50 ms.
- El cliente pierde más del 1 % de los ticks.
- La mediana del RTT se aleja más del 5 % (o 5 ms, lo que sea mayor) del valor calibrado para ese perfil.
- El plugin y el recuento del volumen difieren.
- Haste II falta en algún tick de la ventana, o el jugador muere o se desconecta.

Las descartadas se conservan, con el motivo. Se publican los tres valores, la mediana y el rango. Si el rango supera el 10 % de la mediana, se amplía a cinco repeticiones. Con tan pocas muestras no se afirman diferencias menores que ese rango.

Los relojes de cliente y servidor no se restan entre sí: los eventos se emparejan por posición y orden, y las latencias se miden solo con el reloj del cliente.

## 8. Regla de decisión

Propuesta fijada **antes** de medir. Se aplica a `baritone-ajustado`, con Haste II y 245 ms:

| Resultado | Decisión |
|---|---|
| ≥ 15 bloques/s | Baritone basta |
| 10 a 15 | Probar primero anchos y orden; controlador propio solo si `rafaga` lo supera en más de un 25 % |
| < 10 | Controlador propio de apuntado, integrado como `IBaritoneProcess`; Baritone sigue navegando |

Si `rafaga` tampoco supera 10, el límite es la red o el servidor: se investiga eso antes de escribir otro controlador.

## 9. Datos

Una carpeta por corrida:

```
runs/<fecha>-<fase>/<escenario>-r<n>/
  manifest.json        versiones, hashes, escenario, semilla, ajustes, RTT calibrado
  client-events.jsonl  eventos del cliente
  server-events.jsonl  eventos del servidor
  summary.json         métricas, validez y motivo de descarte
```

Cada registro lleva `v` (versión de esquema), `tick` y `tNanos` del proceso que lo escribe.

| Origen | `type` | Campos |
|---|---|---|
| Cliente | `tick` | posición, enSuelo, giro, categoría, objetivo, hasteRestante |
| Cliente | `action` | secuencia, acción, bloque, estadoPrevio, progresoPorTick |
| Cliente | `ack` | secuencia |
| Cliente | `blockUpdate` | bloque, estado enviado por el servidor |
| Cliente | `blockVisible` | bloque, de, a, causa (predicción, confirmación, actualización) |
| Cliente | `rtt` | ms |
| Servidor | `break` | bloque, estado, cancelado |
| Servidor | `tickStats` | mspt |

Los eventos se guardan en memoria y se escriben desde otro hilo, para no frenar el juego. `runs/` no se versiona; los resúmenes sí, en `docs/resultados/`.

## 10. Trabajo que sigue (parte 2)

1. Instalar JDK 25.
2. Levantar Paper con un comando y preparar los terrenos por RCON.
3. Calibrar Toxiproxy a 0, 100, 245 y 350 ms.

**Terminada cuando** un comando deja el servidor listo, dos preparaciones seguidas dan el mismo terreno y el RTT medido a 245 ms cae entre 240 y 250.

## Por confirmar durante la implementación

- Nombres de los puntos de inyección del cliente 26.3 para predicción y confirmación.

## Resultado de la parte 2 (2026-12-23)

Terminada. `npm run verify` en [bench/](../bench/README.md) comprueba los criterios:

- Los tres terrenos quedan idénticos tras dañarlos y prepararlos de nuevo.
- RTT medido con ping de estado de Minecraft a través de Toxiproxy:

| Perfil | Mediana | p5 | p95 | Muestras |
|---|---:|---:|---:|---:|
| 0 | 0,4 | 0,3 | 0,6 | 60 |
| 100 | 100,6 | 100,3 | 101,2 | 60 |
| 245 | 245,7 | 245,2 | 246,2 | 60 |
| 350 | 350,5 | 350,2 | 351,0 | 60 |
| 245 ± 20 | 245,3 | 231,3 | 258,1 | 600 |
| 245 ± 60 | 243,7 | 202,3 | 284,4 | 600 |

Son pings aislados. Con el tráfico continuo del juego el jitter puede subir la media, porque los paquetes se entregan en orden; eso se medirá desde el mod.

Resuelto: la regla de caída de bloques es `block_drops`, y Toxiproxy casi no añade variación a 0 ms.

## Observación manual del parpadeo (2026-12-23)

Una sesión a ojo del usuario, sin registro de eventos: **no vio parpadeo**.

- Condiciones comprobadas en el servidor: Paper 26.3 sin plugins, 122 + 123 ms sin jitter, Haste II, pico de netherite con Eficiencia V, 20 TPS y 375 bloques despejados.
- Indica que 245 ms de latencia estable sobre Paper no bastan para producirlo. La causa A pierde fuerza en estas condiciones, pero no queda descartada: pudo durar demasiado poco para verse.
- Quedan como sospechosos lo que aquí no está: jitter o pérdida de paquetes, Orey y otros plugins, Cartridge y la carga del servidor real.

## Versión del servidor real (2026-12-23)

- El proxy anuncia `Velocity 1.7.2-26.3`, que solo indica hasta qué versión acepta el proxy.
- El usuario entra con un cliente 1.21.11 y el modpack oficial 1.4.2 es de 1.21.11. Lo más probable es que el servidor de juego siga en 1.21.11 [?]. El registro de `mining-probe` lo confirmará con la marca y los paquetes de datos.
- Confirmado: Cartridge 1.21.11. El usuario mantiene 26.3 como versión objetivo, porque espera que el servidor se actualice antes de usar el software.

## Reglas del servidor sobre mods (consultadas el 2026-12-23)

Se permiten mods de cliente fuera del modpack. Se prohíben los que descargan el mapa, dan ventaja en combate, dejan ver a través de paredes o colocan o rompen bloques automáticamente. También se prohíben Baritone y los scripts que automatizan acciones.

## Hallazgos de las pruebas del mod (Paper 1.21.11 local, 245 ms)

- La Eficiencia llega como atributo enviado por el servidor. Tras cambiar de herramienta hay al menos un viaje de red sin instaminado.
- En el aire la velocidad se divide entre 5 (0,218 frente a 1,089 por tick). Un empujón de un mob corta el instaminado.
- La confirmación tarda unos 270 ms de mediana con 245 ms de red: el resto es la espera al tick del servidor.
