# Análisis inicial

Fecha: 2026-12-23. Complementa a [00-prompt-inicial.md](00-prompt-inicial.md), que es la especificación y no se modifica.

Etiquetas: **[H]** hecho leído en el código o la configuración pública · **[C]** cálculo a partir de hechos · **[?]** hipótesis por probar.
Todavía no hay ningún resultado experimental.

## 1. Versiones

| Componente | 1.21.11 | 26.3 |
|---|---|---|
| Baritone | v1.17.0 (Java 21) [H] | v1.20.0 (Java 25) [H] |
| Paper | build 133, estable [H] | build 278, estable [H] |
| Cartridge | rama `v1.21.11`, último commit 2026-02-10; no vi release, habría que compilarlo [H] | releases listos, último v26.3-73 [H] |
| Orey v1.0.0 | — | catálogo de dependencias en 26.3 y Java 25 [H] |

- Minecraft va por 26.4.1; Baritone no tiene rama para esa versión [H].
- La configuración pública usa Orey v1.0.0 y un plugin para 26.3. Todo apunta a que el entorno de referencia ya pasó a 26.3 [?]. No prueba qué hay en producción.

**Decisión (2026-12-23):** el proyecto usa 26.3. Se descarta 1.21.11, que figura en la especificación original.

## 2. Minado instantáneo

Una rotura es instantánea si `velocidad / (dureza × 30) ≥ 1`. Con stone (dureza 1,5) hace falta velocidad ≥ 45. Fórmula vanilla, por confirmar en el benchmark:

| Pico, Eficiencia V | Sin Haste | Haste I | Haste II |
|---|---:|---:|---:|
| Hierro | 32 | 38,4 | 44,8 ✗ |
| Diamante | 34 | 40,8 | **47,6 ✓** |
| Netherite | 35 | 42 | **49 ✓** |

- Solo diamante o netherite con Haste II llegan al umbral [C]. En el aire o bajo el agua la velocidad cae y se pierde.
- Deepslate (dureza 3) y los minerales (3 a 4,5) **no** son instantáneos ni con Haste II [C].
- Haste II no es una mejora marginal: sin ella cada bloque tarda 2 ticks más el retardo entre bloques [C].

### Baritone (rama 1.21.11)

- `blockBreakSpeed` (6 por defecto) solo se aplica a roturas de varios ticks [H, `BlockBreakHelper`]. No limita el instaminado, pero sí el minado sin poción y el de minerales.
- `BlockBreakHelper` procesa como máximo un bloque por tick: 20 por segundo [H].
- `BuilderProcess` escanea ±5 bloques en orden fijo y toma el primero alcanzable, sin minimizar giros [H]. Exige estar en el suelo y casi apuntando al bloque; si el giro cuesta un tick extra, el techo real sería cercano a 10 por segundo [?]. **Es la primera medición que interesa.**
- `buildInLayers`, `layerHeight` y `layerOrder` ya permiten capas de 3 de arriba abajo [H]. Sirven como línea base sin escribir un controlador.
- `itemSaver` y `allowInventory` están desactivados por defecto; `itemSaverThreshold` es 10; `autoTool` y `considerPotionEffects` están activados [H].
- `IBaritoneProcess` admite prioridades y procesos temporales [H]: es el punto de integración previsto para que no haya dos controladores a la vez.

### Parpadeo de bloques

Hipótesis, sin orden de probabilidad:
1. La confirmación de secuencia llega antes que la actualización del bloque, y el cliente vuelve por un instante al estado anterior.
2. El servidor rechaza la rotura y luego la acepta.
3. Orey coloca mineral en posiciones que el cliente ya había predicho como aire.

Se distinguen registrando, por posición, los tiempos de acción, confirmación y actualización.

## 3. Minerales (Orey)

- Cada bloque natural roto hace una tirada. Si gana, crece una veta conectada al hueco [H].
- Los bloques colocados por jugadores y las vetas generadas quedan marcados y **no vuelven a tirar** [H]. Reparar con stone no genera minerales.
- La veta solo reemplaza bloques de su regla: en la capa uno, stone y cyan_terracotta [H].
- Un cambio de bloque se aplica un tick después de la rotura [H]; con 245 ms el cliente lo ve tarde.

Con las tablas públicas de la capa uno, el 3 % de las roturas da premio y salen unos 0,10 bloques de mineral por bloque natural [C]. A 10 bloques por segundo es un hallazgo cada 3 s.

**Consecuencia:** interrumpir por cada mineral arruinaría el rendimiento. Conviene minar en la misma pasada lo que cae dentro de la capa y agrupar por lotes lo que queda fuera. Las tablas cambian según la capa del Abismo.

## 4. Mochilas (ShulkerPacks)

- Se abren con clic derecho en el inventario o al aire. El servidor abre la ventana un tick después [H].
- Con `allowMultiplePlayers: false`, el valor por defecto, se bloquean los clics sobre un shulker **similar** a otro ya abierto por cualquier jugador [H]. Dos mochilas idénticas, incluso de workers distintos, chocan.
- El guardado compara el título de la ventana con el nombre del objeto [H].
- **Regla de diseño:** cada mochila lleva un nombre único, por ejemplo `W1-ORE-02`.

## 5. DeeperWorld y Cartridge

- El mundo se divide en secciones separadas en X, y al cambiar de sección se teletransporta al jugador [H].
- En las zonas de solape, romper o colocar un bloque **se replica en la otra sección** [H]: contaría doble y podría salirse del volumen autorizado.
- **Regla de diseño:** la identidad de un bloque es `(mundo, sección, x, y, z)`. En la v1 se rechazan volúmenes que toquen un solape.
- Cartridge quita varios reinicios del daño de caída: trepables, telarañas, bayas y algunos teletransportes [H]. No se puede confiar en los trucos habituales de Baritone para caer.
- No encontré parches de Cartridge que toquen la lógica de rotura de bloques (búsqueda por nombre, no revisión completa).

## 6. Órdenes de magnitud [C]

Para 2.000.000 de bloques, unas 41 capas de 128 × 128 × 3 (≈ 122 bloques de alto):

| Bloques/s efectivos | Horas de un worker | Pociones |
|---:|---:|---:|
| 5 | 111 | 2.222 |
| 10 | 56 | 1.111 |
| 15 | 37 | 741 |
| 20 | 28 | 556 |

- Si se guarda todo: unos 31.250 stacks, 1.157 shulkers o 579 cofres dobles.
- Durabilidad: un pico de netherite con Irrompibilidad III rinde unos 8.100 bloques de media, es decir, **unos 246 picos** sin reparar. La stone no da experiencia, así que Mending casi no ayuda.

## 7. Huecos de la especificación

1. **Herramientas.** Con 246 picos de consumo, la reparación o el suministro no puede quedar para el final: decide si el proyecto es viable.
2. **Descarte de stone.** Tirar objetos los deja en el suelo y se vuelven a recoger. Hay que decidir pronto si se guarda o se descarta la mayoría.
3. **Silk Touch.** Reparar con stone exige obtener stone y no cobblestone: un pico con Silk Touch o un suministro aparte.
4. **Prioridad de minerales caídos.** Seguida al pie de la letra provoca paradas constantes. Propongo un umbral por cantidad, distancia y tiempo restante del objeto.
5. **Lease y latencia.** El worker debe detenerse con un margen antes de que venza el lease, usando su reloj monótono.
6. **Dónde se ejecuta.** Resuelto el 2026-12-23: en un servidor propio del usuario, clon de Mine in Abyss. El worker llevará una lista de servidores permitidos: localhost y ese servidor.
   - Varios plugins de la configuración son de pago o privados (Nexo, ModelEngine, MythicMobs Premium y otros). El clon necesita sus propias licencias o prescindir de ellos.

## 8. Plan por partes

| Parte | Entrega | Se da por terminada cuando |
|---|---|---|
| 1 | Diseño del benchmark: métricas, escenarios, formato de datos | Está aprobado |
| 2 | Servidor local Paper reproducible y simulador de latencia y jitter | Un comando lo levanta y el RTT medido coincide |
| 3 | Mod de diagnóstico pasivo | Exporta la secuencia acción, confirmación y actualización |
| 4 | Benchmark: manual y Baritone, con y sin Haste II | Tres repeticiones por escenario |
| 5 | Decisión: ¿basta Baritone o hace falta un controlador propio? | Hay un ADR con datos |
| 6 | Worker individual | Completa una capa sin intervención |
| 7+ | Orquestador, dashboard y validación | Según el roadmap original |

El orquestador espera a la parte 5: el rendimiento real define cuántos workers hacen falta y el tamaño de sector.

Para reducir la matriz del benchmark, primero Paper con 0 y 245 ms. Vanilla, Cartridge, Orey y el resto de latencias se añaden cuando esa base sea estable.

## 9. Entorno de desarrollo

- Instalados: .NET 10.0.401, Node 24.21, Docker 29.8, Git 2.56.
- JDK 25 (Temurin) instalado el 2026-12-23.
- La ruta contiene "OneDrive", pero es solo el nombre de la carpeta: no se sincroniza con la nube (confirmado por el usuario).
- La carpeta aún no es un repositorio Git.

## Fuentes revisadas

Baritone 1.21.11 `d0a86df` · Cartridge `93875b0` · Orey `a7bd274` · ShulkerPacks `4f1618d` · DeeperWorld `1a5e2e9` · server-config `59acba4`.
Pendientes: Geary, MythicMobs (configuración), HiddenOre, MineInAbyss (maldición), wiki y documentación.
