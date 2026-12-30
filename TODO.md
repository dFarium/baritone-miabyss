# TODO: Distributed Mining Orchestrator

Mapa de ruta del proyecto. Se actualiza sobre la marcha; «Ahora» es lo que está en curso.

- La referencia de alcance es [docs/00-prompt-inicial.md](docs/00-prompt-inicial.md); `§n` indica su sección. Si esto la contradice, manda la especificación, salvo en los [cambios acordados](#cambios-acordados-respecto-a-la-especificación).
- Lo que el usuario ya respondió está en [docs/05-contexto-operativo.md](docs/05-contexto-operativo.md).
- `[x]` hecho y comprobado · `[~]` empezado o sin probar · `[ ]` pendiente · 👤 depende del usuario.

## Ahora: optimizar el worker

Actualizado el 2026-12-29. Mediciones y decisiones: [tiempos del worker](docs/resultados/2026-12-29-tiempos-del-worker.md). El orden es una propuesta; lo decide el usuario.

**Simulador, al 2026-12-30:** la corrida completa ya se simula y el trabajo total sale a un 0 % del juego. Con 14 partidas, las actividades principales quedan a un 10 % o menos; las excepciones, de pocos ticks o poco frecuentes, están en el resultado. Pasos en [docs/24](docs/24-retomar-simulador.md), números en [el resultado](docs/resultados/2026-12-30-corrida-completa-simulada.md).

| Prioridad | Tarea | Estado | Pasos o dato |
|---|---|---|---|
| — | Traza fina, resumen por estado y medición de 2 y 8 workers | [x] | |
| — | Paredes sin pausas, hueco por hueco | [x] | 44 → 19 s por worker |
| 0 | Grabación completa ([docs/20](docs/20-grabacion.md)) | [~] | Probada: 5 de 6 comprobaciones, 0,16 ms por tick. Falta anotar la durabilidad de los picos sin usar |
| 0 | Simulador fuera del juego ([docs/21](docs/21-simulador.md)) | [~] | 1. Mover, recoger y picar (recogida final), a menos de un 10 % de lo real · 2. Paredes y carriles con muchas semillas · 3. Lag variable · 4. Hambre y depósito · 5. Varios workers. Meta: 5 s o menos por corrida |
| 0 | Parámetros del worker desde un archivo, sin recompilar | [~] | Hecho y probado en el simulador; falta usar un archivo en el juego. Pedido del usuario. Mismo archivo en el simulador y en el juego ([docs/21](docs/21-simulador.md)) |
| 1 | Heurística por pesos, con el Haste primero ([docs/23](docs/23-heuristica.md)) | [ ] | Pedido del usuario. Picar mientras dure la poción; limpiar, recoger y depositar cuando se acabe |
| 1 | Recogida final de objetos | [ ] | Con el simulador. Subió de 11 a 22 s por worker. Mejorar el orden, medir con 2 workers y 4 sectores |
| 0 | Atasco al volver al carril ([detalle](docs/resultados/2026-12-30-atasco-volver-al-carril.md)) | [x] | Pica lo que estorba y avisa si no avanza. Cuatro corridas en el juego sin atascos |
| 0 | Paredes en el simulador: trabajaba distinto que en el juego | [x] | Eran las marcas de Orey del banco y la Eficiencia, que llega con atraso ([detalle](docs/resultados/2026-12-30-corrida-completa-simulada.md#de-dónde-venían-las-diferencias)) |
| 1 | Paredes: tapar y picar por tandas | [ ] | Cada vuelta del bloque al pico cuesta 3-5 ticks de más con 100 ms de ping. Probarlo en el simulador |
| 0 | Paradas del worker en semillas raras ([detalle](docs/resultados/2026-12-30-corrida-completa-simulada.md#paradas-del-worker-encontradas-y-arregladas)) | [x] | Nueve arregladas; 564 de 564 semillas nuevas terminan y 7 partidas en el juego sin paradas |
| 1 | Empujar contra mineral del sector vecino | [ ] | 100 ticks cada vez. 12 % de las semillas con 2 workers; 7 veces en una partida con 8 |
| 1 | Repasos que obligan a excavar otra vez | [ ] | 2 de las 5 últimas partidas. Averiguar qué quedó sin picar |
| 0 | Una hora de simulación | [ ] | Ensayada un minuto. Unas 40.000 corridas y 40 MB (cálculo). Espera la decisión del usuario |
| 4 | El banco falla a veces al medir el ping | [ ] | Dos veces; al repetir arranca. Causa sin averiguar |
| 1 | Objetos bloqueados a fin de carril | [ ] | Hasta 5 s por objeto; un atasco de 18 s. No ir si el camino recto está bloqueado |
| 2 | Picar al cambiar de carril | [~] | Programado, pero `mueve-carril` no bajó (4,6 → 6 s). Averiguar la causa |
| 3 | Estación de lava con 8 workers | [ ] | `depo-lava`: hasta 103 s en un worker. Averiguar la causa |
| 4 | Mochilas que no ahorran viajes | [x] | Era la prueba: empezaban sin pan. Con pan, 3 viajes para 4 sectores en vez de 4 (medido, 1 corrida) |
| 4 | La cuota no cuenta lo que va en las mochilas | [ ] | El worker sigue sacando piedra con Toque de seda hasta el primer depósito: 1.791 piedras a la lava y 343 de adoquín para una cuota de 1.500. Contar lo guardado en mochilas |
| 5 | Entregas de repaso de más con 8 workers | [ ] | 7 de más y una excavación repetida |
| 6 | Picar durante los viajes con Baritone | [ ] | `mueve-sector`: suele haber un bloque al alcance |
| 6 | Buscador de caminos propio en lugar de Baritone | [~] | Aceptado por el usuario si funciona en todas las situaciones del worker. El mismo en el simulador y en el juego. Baritone sigue por defecto hasta probarlo |
| 7 | Registrar las decisiones de reparto | [~] | Va dentro de la grabación. El orquestador guarda la asignación, pero no el motivo, los otros sectores libres ni por qué espera un worker (`Engine.Dispatch.cs`) |
| 8 | Registro escueto para el uso real | [ ] | Interruptor y borrado de lo antiguo en `dispatch_log`; decidir qué guarda el dashboard |
| Aparcado | Reparto por tramos | [~] | Rama local `reparto-por-tramos`, sin compilar ni probar. `espera-cuarto` es el 30 % del tiempo con 8 workers |

## Dónde estamos

**Parte 4 de 7: benchmark.** El controlador propio ya supera su meta en una sola pasada.

| Parte | Contenido | Fase original (§22) | Estado |
|---|---|---|---|
| 1 | Diseño del benchmark | 1 y 3 | Hecha |
| 2 | Servidor local y simulador de latencia | 2 | Hecha |
| 3 | Mod de diagnóstico pasivo | 2 | Hecha |
| **4** | **Benchmark** | 3 | **En curso** |
| 5 | Decisión de controlador ([ADR](docs/06-adr-controlador.md)) | 3 | Hecha |
| 6 | Worker individual | 4 | Funciones hechas y probadas; en optimización |
| 7 | Orquestador | 5 | En curso: servidor y mod conectados y probados en el juego |
| 8 | Dashboard | 6 | Primera versión hecha, con workers simulados |
| 9 | Validación | 7 | Pendiente |
| 10 | Uso real | — | Bloqueada: faltan condiciones del staff y el mapa nuevo |

**Lo siguiente, en orden:**

1. ~~Piso completo antes de bajar, con un worker lento, y última pasada de 2 de alto~~ (hecho).
2. ~~Base del worker: tareas, pausar y reanudar~~ (hecha).
3. ~~Depósito con cofre sin fondo~~ (hecho).
4. ~~Mod conectado al orquestador, en el juego~~ (hecho).
5. ~~Depósito con varios cofres y con varios workers~~ (hecho).
6. ~~Mineral de las paredes y parchado ([docs/11](docs/11-paredes.md))~~ (hecho).
7. ~~Rampa al depósito del fondo, existente o excavada ([docs/08](docs/08-deposito.md))~~ (hecha, con hasta 4 workers).
8. ~~Cuota de piedra con estación de lava fija junto al depósito ([docs/08](docs/08-deposito.md))~~ (hecha, con hasta 4 workers).
9. ~~Rampa con fluidos en el trazado, y retomarla tras un cierre~~ (hecha).
10. ~~Dos picos y una cuota por tipo de piedra ([docs/14](docs/14-herramientas.md))~~ (hecho, con 1 worker).
11. ~~Compactar minerales y recambio de picos~~ (hechos) ([docs/14](docs/14-herramientas.md)).
12. ~~Pociones y comida ([docs/15](docs/15-pociones-y-comida.md))~~ (hechas, con 1 worker).
13. ~~Seguridad con cuarto seguro ([docs/16](docs/16-seguridad.md))~~ (hecha, con mobs simulados).
14. ~~Mochilas ([docs/17](docs/17-mochilas.md))~~ (hechas, con 1 y 2 workers).

Forma de trabajo: la sesión principal supervisa y Sonnet ejecuta (ver CLAUDE.md). Si el agente `implementador` no aparece, usar el general con `model: sonnet` y pedirle que lea `.claude/agents/implementador.md`. Máximo 6 instancias a la vez.

## Parte 4: benchmark

### Fase A: Baritone frente a la referencia
- [x] 30 corridas válidas de 30. [Resultados](docs/resultados/2026-12-23-fase-a.md): Baritone ajustado, 8,29 bloques/s con Haste II y 245 ms.
- [x] La regla de decisión pide controlador propio (menos de 10 bloques/s).
- [x] Repetidas las 6 corridas de `rafaga` con el teletransporte corregido: 0 bloques revertidos.

### Controlador propio
- [x] Carriles de 3 × 3 con giro y rotura en el mismo tick. Diseño: [docs/03](docs/03-diseno-controlador.md).
- [x] Medido a 245 ms, 3 corridas por escenario:

  | Escenario | Bloques/s |
  |---|---:|
  | Piedra, Haste II | 19,30 |
  | Con 9 % de minerales, Haste II | 16,89 |
  | Sector completo, Haste II | 17,11, con 0 restos |
  | Piedra, sin Haste | 7,77 |

- [x] 0 roturas fuera del área.
- [x] Paquetes frente a Baritone: 73,6 por segundo contra 51,9, pero 3,8 por bloque contra 6,0.
- [x] Paquetes frente al usuario minando a mano: 70,3 por segundo en el peor tramo contra 77,0. Muestra corta, de 16 s.
- [ ] Ampliar esa muestra a 1 o 2 minutos.
- [x] **Varias pasadas seguidas**, con 0 restos en 4.335 bloques. Probado, en un terreno de más de 3 de alto. El área real son 49 pasadas de 3, o 30 de 5.
- [x] **Pasadas de 5 de alto**: funcionan y ahorran un 36 % de camino, con 3 corridas por forma (pedido del usuario): 147 son 29 pasadas de 5 y una de 2. Se comparan con las de 3 en 17 × 17 × 15 (fase `H`).
- [x] Área cuyo ancho no es múltiplo de 3: en 128 queda un carril de 2. El terreno de 17 lo cubre.
- [ ] Última pasada de menos de 3 de alto (§5).
- [x] Roturas rechazadas con minerales: el controlador los pica con un tick de margen y el jitter las hace subir (hasta el 18 % de los minerales con ±60 ms). Cuesta cerca de un 3 % y no pierde nada.
- [x] [Resultados escritos](docs/resultados/2026-12-23-controlador-propio.md).
- [x] Corrida de 180 s: 19,07 bloques/s; no baja de ritmo como Baritone.

### Benchmark en paralelo
- [x] 4 instancias a la vez (`npm run bench:par`), cada una con sus puertos y carpetas. Las cifras coinciden con las de una sola.
- [x] docs/02 actualizado: decía que las corridas iban de una en una.
- [x] 8 workers en un solo servidor (`npm run bench:team`), sin Gradle por juego: 118 bloques/s sumados, 0 restos y 20.644 de 20.644 objetos. [Resultados](docs/resultados/2026-12-24-equipo.md).
- [x] 8 workers con 3 pasadas: 115 bloques/s, 0 restos, 0 caídas y 61.839 de 61.839 objetos.
- [x] Piso completo antes de bajar, con repaso de cada piso, un worker lento y el último piso de 2 de alto. 49.152 bloques, 0 roturas adelantadas.
- [ ] Si un piso no queda limpio, volver a limpiarlo en vez de detener la corrida (parte 6).
- [x] Freno de memoria: cierra las instancias si quedan menos de 1,5 GB libres.

### Fase B: patrones (§5) — [docs/04](docs/04-fases-b-y-d.md)
- [x] Anchos 1, 3, 5 y 7. [Resultados](docs/resultados/2026-12-24-fase-b.md).
- [x] Recogida de objetos: 100 % con 0 restos, a 16,49 bloques/s. Se elige el carril de 3 × 5.
- [x] Zona de 32 × 64: 61.752 de 61.754 objetos tras corregir el controlador. [Resultados](docs/resultados/2026-12-24-zona-grande.md).
- [x] Terreno con minerales, varias pasadas: 17,41 bloques/s y 0 restos.

### Fase C: red (§15)
- [x] 100 ms, 350 ms, 245 ± 20 ms y 245 ± 60 ms: mismo ritmo (18,91 bloques/s), 0 restos y 0 parpadeos. [Resultados](docs/resultados/2026-12-24-fase-c.md).

### Fase D: servidores (§14, §15) — [docs/04](docs/04-fases-b-y-d.md)
- [x] Variantes escritas en `bench/src/variants.ts`, con hash fijado.
- [x] Conectadas al benchmark (`--variante`); las cuatro arrancan.
- [x] Vanilla y Cartridge rinden igual que Paper (18,91 bloques/s); con Orey, 17,33. 0 restos en las 12 corridas. [Resultados](docs/resultados/2026-12-24-fase-d.md).
- [x] Orey: vetas en el 2,91 % de la piedra rota. Medido en las corridas, porque `/orey inspect` y `/orey simulate` exigen un jugador.
- [x] Recogida con Orey: 100 % de la piedra, el carbón, el hierro y la grava, a 15,35 bloques/s. [Resultados](docs/resultados/2026-12-24-recogida-orey.md).

### Preguntas que debe responder (docs/02 §1)
- [x] P1: ¿cuánto logra Baritone? Unos 8,3 bloques/s con Haste II.
- [x] P2: ¿cuánto quita la latencia? Casi nada entre 0 y 245 ms.
- [x] P3: ¿qué causa el parpadeo? Con latencia estable, las vetas de Orey (97 % de los casos); sin Orey no aparece, tampoco con jitter de ±60 ms.
- [x] P4: ¿qué ancho rinde más? De 3 a 7 casi igual (18,91 a 19,20); decide la recogida.
- [x] P5: ¿cuánto rinde una poción de verdad? 3.433 bloques, sin contar el tiempo de beber.

### Simulación acelerada
- [x] Probada y aparcada (2026-12-24). A 3× solo cuadra la piedra; con vetas se rechaza el 40 % de los minerales ya a 2×. Se sigue a velocidad normal.

## Parte 5: decisión
- [x] ADR aprobado por el usuario el 2026-12-24: [docs/06](docs/06-adr-controlador.md).
- [x] Ancho de carril (3 × 5) y sector (16 × 16), en el ADR.
- [x] Horas, pociones y picos recalculados, en el ADR.

**Terminada cuando** el ADR está escrito y el usuario lo aprueba.

## Parte 6: worker individual

### Base
- [ ] Separar la lógica de dominio de las APIs de Minecraft: `worker-core`, `minecraft-adapter` y `baritone-adapter` (§21).
- [x] Base de tareas con las 8 prioridades (§17): una sola actúa por tick. [Resultados](docs/resultados/2026-12-24-base-worker.md). Cada tarea se añade con su función.
- [x] Interrupciones seguras y estado guardado para reanudar: pausa, visita y cierre del juego, también en pleno traslado.
- [x] Un solo componente mueve al jugador a la vez (§7). Baritone hace los traslados, sin romper ni colocar.
- [ ] Que Baritone evite la franja de un vecino que ya bajó de piso.
- [ ] Lista de servidores permitidos.
- [ ] Como máximo una rotura por tick, y paquetes medidos en cada corrida. Sin freno automático (decisión del usuario, 2026-12-24).

### Excavación (§5)
- [ ] Volumen por coordenadas, sin romper nada fuera de los límites.
- [ ] Verificar cada pasada completa antes de bajar.
- [x] Rechazar zonas de solape de DeeperWorld: solo se admiten áreas y sitios entre Y −224 y 224 ([docs/18](docs/18-arranque-y-mapa.md)). Con eso no hace falta parar por altura.
- [ ] Bloques especiales: deepslate, grava que cae, agua y lava.

### Minerales (§8)
- [ ] Detectar vetas nuevas y mantener una cola sin duplicados.
- [ ] Decidir entre extracción inmediata y por lotes, con datos.
- [ ] Recoger los minerales caídos antes de seguir con stone.
- [ ] Medir recogidos / rotos por carril y repasar si baja del umbral.

### Reparación (§9)
- [ ] Mineral en la pasada actual: extraer sin rellenar.
- [ ] Mineral en pasadas futuras: dejarlo o reparar el suelo.
- [x] **Hecho** ([resultados](docs/resultados/2026-12-24-paredes-y-rampa.md)). Mineral en las paredes: sacarlo, recogerlo y **parchar el hueco** (decisión del usuario del 2026-12-24). Solo dentro del límite autorizado. Solo cuenta como pared el contorno del **área completa**, más el fondo final y el techo de la primera pasada; el límite con el sector de otro worker no se parcha. El worker debe conocer los dos límites. En la fase D quedaron unos 60 bloques por corrida, casi todos en las paredes.
- [ ] Registrar y verificar las reparaciones pendientes. Reserva de bloques configurable.

### Inventario y mochilas (§10)
- [x] Adaptador de ShulkerPacks: abrir, verificar el contenido y confirmar cada transferencia.
- [x] Nombre único por mochila, por ejemplo `W1-ORE-02`: dos mochilas iguales abiertas a la vez se bloquean.
- [x] De 1 a 9 mochilas por worker, minerales primero. [Resultados](docs/resultados/2026-12-25-mochilas.md), con 2.
- [ ] Medir 9 mochilas con el depósito lejos.

### Depósitos (§11)
- [x] Investigada la maldición y las formas de subir: [docs/09](docs/09-maldicion-y-subida.md). La escalera de mano queda descartada.
- [x] 👤 Depósito definitivo: uno fijo al fondo, fuera del área, con rampa.
- [x] Rampa al fondo: excavarla si no existe y recoger lo que caiga en ella ([resultados](docs/resultados/2026-12-24-paredes-y-rampa.md)).
- [x] Rampa con 2 y 4 workers, y por los cuatro lados.
- [x] Rampa con fluidos en el trazado, y retomarla tras un cierre.
- [ ] Medir cuánto cuesta un viaje al fondo y decidir si compensan depósitos temporales.
- [ ] Contenedores por categoría, estación de espera y zonas seguras.
- [ ] Depositar, reabastecerse y volver.
- [ ] Cadencia máxima configurable en el worker, para poder bajarla en marcha.
- [x] Cuota de stone de 34.560 entre todos; al llegar, destruir la sobrante en una estación de lava fija junto al depósito (usuario, 2026-12-25; [resultados](docs/resultados/2026-12-25-estacion-de-lava.md)).
- [ ] 👤 Construir la estación de lava: un bloque de 1 de alto delante y los cofres a 4 casillas o más.
- [ ] Política de saturación: **nunca descartar minerales**; si no cabe nada más, parar y avisar.
- [ ] Pruebas, en el orden propuesto por el usuario (2026-12-24):
  1. **Hecho, 7 corridas válidas** ([resultados](docs/resultados/2026-12-24-deposito.md)). Cofre sin fondo (se vacía solo y cuenta lo recibido): ir, depositar, volver y seguir donde estaba, sin perder nada en el suelo durante el viaje.
  2. **Hecho** ([resultados](docs/resultados/2026-12-24-deposito-equipo.md)). **Varios cofres reales por categoría:** al llenarse uno, pasar al siguiente. Incluye el cofre que se llena a mitad de una transferencia.
  3. **Hecho.** **Todos llenos:** parar y avisar sin tirar nada, y reanudar cuando haya sitio.
  4. **Hecho.** **Varios workers en los mismos cofres:** otro ocupa el hueco que se iba a usar.
  5. Lo mismo con mochilas.

### Pociones (§12)
- [x] Beber antes de que acabe el efecto y nunca antes de un trayecto largo ([docs/15](docs/15-pociones-y-comida.md), [resultados](docs/resultados/2026-12-25-pociones-y-comida.md)).
- [x] Seguir sin Haste II si se acaban, sin repetir alertas.
- [x] Gestionar botellas vacías y medir bloques por poción.
- [x] Comer y reponer comida.
- [ ] Comprobar que se reconoce la poción real del servidor (`geary:prefabs`), con una muestra de `mining-probe`.

### Herramientas (§13)
- [x] Vigilar la durabilidad, cambiar a tiempo y no agotar nunca un pico ([resultados](docs/resultados/2026-12-25-recambio-picos.md)).
- [ ] Verificar `autoTool`, `itemSaver`, `allowInventory` y `considerPotionEffects` en Baritone 1.20.0.
- [x] Estrategia de Toque de seda y Fortuna, con cuota aparte para `stone` y `cobblestone` ([docs/14](docs/14-herramientas.md)).
- [x] Compactar los minerales en bloques junto al depósito ([resultados](docs/resultados/2026-12-25-compactado.md)).
- [x] Suministro desde un cofre `tools`; los repara el usuario. El área gasta unos 296 picos de netherite.

### Seguridad (§16)
- [x] ThreatMonitor: pasivos, dóciles, hostiles y desconocidos, sin fiarse del tipo vanilla.
- [x] Retirada inmediata al cuarto seguro, sin combate, y vuelta automática cuando la zona esté despejada, con umbrales contra oscilaciones.
- [x] Alerta si la retirada dura más de 5 minutos (solo con prueba automática).
- [x] Muerte: registrar, reaparecer, ir al cuarto seguro, avisar y quedar detenido hasta que el usuario lo reactive (confirmado el 2026-12-25).
- [ ] Probar en el juego la retirada por poca vida y comer en el cuarto. [Resultados](docs/resultados/2026-12-25-seguridad.md).
- [ ] Caídas, maldición y física de Cartridge.
- [ ] Probar la hipótesis del techo: con roca a menos de 20 bloques por encima no deberían aparecer mobs (docs/03 §8).

**Terminada cuando** un worker completa una pasada entera sin intervención.

## Parte 7: orquestador (.NET 10, PostgreSQL)

Diseño: [docs/10](docs/10-orquestador.md). Se adelanta a la parte 6 mientras no se puede abrir Minecraft (usuario, 2026-12-24).

- [x] Contratos versionados, con identificador, reintentos, deduplicación y orden. Faltan los de amenazas, pociones, muerte y saturación, que llegan con la parte 6.
- [x] Autenticación de workers. **Los workers no se conectan directamente a PostgreSQL.**
- [x] Registro, sesiones y heartbeats (§6).
- [x] Leases y generaciones de asignación: una asignación vieja no puede cambiar el estado de una nueva.
- [x] Al perder la conexión o vencer el lease, el worker se detiene, con margen y reloj monótono. Falta verlo en el juego.
- [ ] Antes de reasignar un sector, confirmar que el worker anterior paró y revisar el terreno real.
- [x] Reparto: sectores de 16 × 16 (un chunk), pedidos por el usuario; 64 por pasada. Cada worker hace sectores vecinos. **Nadie baja hasta que el piso completo esté terminado y verificado** (regla del usuario, 2026-12-24).
- [ ] Coordinar depósitos compartidos y minerales en los límites entre workers.
- [x] Órdenes idempotentes de pausa, reanudación y detención.
- [x] Repartir solo sectores alcanzables: quien ya bajó no puede subir 5 bloques para ir a otro.
- [x] 69 pruebas automáticas (8 con la conexión real del mod y una excavación simulada), que pueden guardarse en PostgreSQL como evidencia ([README](orchestrator/README.md)).
- [ ] Lugar de espera seguro: quien espera encima de un sector ajeno caería al excavarlo.
- [x] Cliente del orquestador en el mod ([docs/12](docs/12-mod-y-orquestador.md)): conectar, latir, detenerse solo a los 7 s y trabajar por sector asignado. **Probado en el juego** ([resultados](docs/resultados/2026-12-24-orquestado.md)), incluido el cierre a mitad.
- [x] Que el runner de `bench/` sepa lanzar el controlador `orquestado` contra el orquestador.
- [x] Corridas en el juego de docs/12, válidas también dentro de una cuenca de 20: un worker en 2 sectores, 4 workers en 2 × 2 con dos pisos, y un worker que se cierra a mitad.
- [x] Bajar a un piso ya abierto: quien está justo encima se deja caer al sector a medias ([resultados](docs/resultados/2026-12-24-orquestado.md)). Falta provocar en el juego el repaso desde arriba.
- [x] Acceso a datos con Entity Framework Core, sin SQL propio (pedido del usuario, 2026-12-24).
- [x] Esquema de la base de datos (§18). Métricas agregadas, sin una escritura por bloque.
- [ ] Docker Compose para orquestador, PostgreSQL y dashboard. Sin Redis, RabbitMQ ni Kafka.

**Terminada cuando** varios workers se reparten un volumen y el sistema se recupera de una desconexión.

## Parte 8: dashboard (Vue 3, SignalR) — §20

Diseño: [docs/13](docs/13-dashboard.md). Lo sirve el orquestador en `http://127.0.0.1:5280`. Las casillas abiertas esperan datos que el worker aún no envía (parte 6).

- [x] Proyectos: crear, coordenadas, tamaño de pasada y sector; pausar, reanudar y detener.
- [x] Progreso global, por capas y por sectores: volumen despejado, no bloques minados.
- [x] Cambiar en marcha cuántos workers trabajan y su cadencia, por si el staff pide bajarla (pedido del usuario, 2026-12-24).
- [x] Workers: estado, sector, avance y conexión.
- [x] Workers: posición, salud, hambre, durabilidad, Haste e inventario.
- [x] Logística: sitios declarados y aviso de depósito lleno. No se ve cuánto queda en cada cofre.
- [x] Métricas: ritmo y tiempo restante estimado.
- [ ] Métricas: bloques por poción, tiempos y latencia.
- [x] Alertas: cuota llena, sectores que se rehacen, plazos vencidos y desconexiones.
- [x] Alertas: amenazas largas, muertes, falta de pociones o comida, herramientas y saturación.
- [ ] Alertas: tareas estancadas.
- [x] Declarar y corregir depósito, cuarto seguro, accesos y servidor de destino desde la página. [Resultados](docs/resultados/2026-12-25-dashboard-configuracion.md).

## Parte 9: validación — §22, fase 7

- [x] Todo a la vez en un área acotada: 4 workers, 8 sectores. [Resultados](docs/resultados/2026-12-25-todo-a-la-vez.md).
- [ ] 8 workers a la vez en un servidor local.
- [ ] Piso real de 128 × 128, solo cuando la solución completa pase las pruebas de punta a punta en áreas acotadas (decisión del usuario, 2026-12-24).
- [ ] Desconexiones y caída del orquestador.
- [ ] Saturación, pérdida de herramientas, amenazas y muerte.
- [ ] Ejecuciones de varias horas.
- [ ] Cambio de versión de Minecraft.
- [ ] Memoria: cada juego usa unos 1,2 GB. Medir 8 juntos en la PC del usuario.

## Parte 10: uso real

Nada automatizado se conecta al servidor de Mine in Abyss hasta completar los tres primeros puntos. `bench-client` sigue limitado a 127.0.0.1.

- [x] 👤 Límites del staff: amplios; avisarán si hay que bajar la cadencia (2026-12-24).
- [x] 👤 Confirmar el permiso del staff (confirmado el 2026-12-25).
- [x] Configurar desde el dashboard el servidor de destino, el área y el depósito, con lista de servidores permitidos.
- [ ] Que el mod acepte el servidor de destino. Hasta la tarea real, solo 127.0.0.1.
- [x] Arrancar el worker desde un juego normal ([docs/18](docs/18-arranque-y-mapa.md)).
- [x] Volver solo tras un reinicio del servidor, y no trabajar si el proxy lo pasa a otro mundo (esto último, solo con pruebas automáticas).
- [ ] 👤 Coordenadas del área en el mapa nuevo.
- [x] 👤 Cuota de stone: unos 10 cofres dobles, 34.560 bloques. Todo lo demás se conserva.
- [ ] 👤 Armar el depósito y el cuarto seguro.
- [ ] Reunir pociones, mochilas y picos: el servidor empieza de cero.
- [ ] Comprobar la versión del servidor: 1.21.11 o 26.3.
- [ ] Empezar con un solo worker vigilado e ir sumando.

## Números de referencia

Son cálculos, no mediciones, salvo donde se indica. Las filas de tiempo suponen que se rompe sin pausas: faltan trayectos, depósitos y retiradas.

| Dato | Valor |
|---|---|
| Área | 128 × 128 × 147 = 2.408.448 bloques: 49 pasadas de 3, o 29 de 5 y una de 2 |
| A 115 bloques/s entre 8 (medido: 3 pasadas, sectores de 16 × 16, vetas y recogida) | 5,8 h, unas 47 h de worker |
| Pociones a ese ritmo | Unas 931 |
| A 8,29 bloques/s (Baritone, medido) | 80,7 h de worker, unas 1.614 pociones |
| Si se guarda todo | Unos 1.394 shulkers |

## Cambios acordados respecto a la especificación

| Especificación | Ahora | Motivo |
|---|---|---|
| Minecraft 1.21.11 | 26.3 | Decisión del usuario; el servidor real pasaría a esa versión |
| Unos 2.000.000 de bloques | 2.408.448 | Medidas reales del área |
| Solo entornos locales o autorizados | Igual, más un permiso puntual del staff | Informado por el usuario; condiciones en la parte 10 |
| Pasadas de 3 de alto | 5 de alto; en medición frente a 3 | Pedido del usuario: menos movimientos por bloque |
| Baritone mina | Baritone solo navega; mina el controlador propio | [ADR](docs/06-adr-controlador.md) aprobado |
| Stone como descarte posible | Guardar una cuota y no perder materiales | Pedido del usuario |

## Mantenimiento
- [ ] Commit de la parte 4, cuando el usuario lo pida. El push lo hace el usuario.
