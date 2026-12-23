# Proyecto: Distributed Mining Orchestrator

## 1. Objetivo general

Desarrollar un sistema distribuido, modular y tolerante a fallos para realizar excavaciones de gran volumen en Minecraft Java Edition, utilizando múltiples instancias del juego como workers, coordinadas mediante un orquestador central y un dashboard web.

El volumen inicial estimado es de aproximadamente 2.000.000 de bloques, principalmente de stone.

Priorizar:

- Rendimiento efectivo.
- Aprovechamiento de pociones.
- Fiabilidad durante ejecuciones prolongadas.
- Recuperación ante fallos.
- Mantenibilidad.
- Compatibilidad con futuras versiones de Minecraft.
- Reutilización de funcionalidades existentes de Baritone.

Las funcionalidades de automatización deben desarrollarse y probarse en servidores locales o expresamente autorizados.

## 2. Entorno de referencia

El entorno de referencia es Mine in Abyss.

- Minecraft Java Edition 1.21.11.
- Posible actualización próxima a una versión superior.
- Latencia aproximada de 245 ms RTT.
- No hay beacons disponibles.
- Existen pociones personalizadas de Haste II con duración de 3 minutos.
- Existen mochilas implementadas mediante shulker boxes que pueden abrirse directamente desde el inventario o la hotbar.
- El servidor genera minerales dinámicamente alrededor de los bloques naturales minados.
- Existen mobs personalizados, mecánicas de maldición y modificaciones al funcionamiento vanilla.

Durante el instaminado se observa un parpadeo de bloques: desaparecen, reaparecen brevemente y finalmente desaparecen.

No está confirmado si este comportamiento afecta realmente el rendimiento o es una discrepancia visual entre cliente y servidor.

Mine in Abyss prohíbe expresamente la automatización mediante Baritone en su servidor público. El desarrollo debe restringirse a entornos de pruebas locales o autorizados.

## 3. Repositorios de referencia

Investigar los siguientes proyectos:

- Baritone: https://github.com/cabaletta/baritone
- Baritone 1.21.11: https://github.com/cabaletta/baritone/tree/1.21.11
- MineInAbyss: https://github.com/MineInAbyss/MineInAbyss
- Cartridge: https://github.com/MineInAbyss/Cartridge
- HiddenOre: https://github.com/MineInAbyss/HiddenOre
- Orey: https://github.com/MineInAbyss/Orey
- DeeperWorld: https://github.com/MineInAbyss/DeeperWorld
- ShulkerPacks: https://github.com/MineInAbyss/ShulkerPacks
- Geary: https://github.com/MineInAbyss/geary
- Geary PaperMC: https://github.com/MineInAbyss/geary-papermc
- Mobzy: https://github.com/MineInAbyss/Mobzy
- Configuración pública: https://github.com/MineInAbyss/server-config
- Documentación: https://docs.mineinabyss.com/
- Wiki: https://wiki.mineinabyss.com/

Consideraciones:

- HiddenOre es el sistema histórico de generación de minerales.
- Orey es una reimplementación más reciente.
- Mobzy es un proyecto archivado.
- Existen configuraciones públicas relacionadas con MythicMobs.
- Parte de la configuración del servidor sigue siendo privada.
- No asumir qué versiones o configuraciones específicas están desplegadas en producción.

## 4. Stack tecnológico propuesto

### Worker

- Java.
- Fabric.
- Gradle.
- Baritone como dependencia.
- Cliente WebSocket.

### Orquestador

- .NET 10.
- ASP.NET Core Minimal API.
- PostgreSQL.
- Npgsql.
- WebSockets para comunicación bidireccional con workers.
- SignalR para actualizaciones del dashboard.

### Dashboard

- Vue 3.
- Visualización en tiempo real.
- Gestión de proyectos, regiones, workers y eventos.

### Infraestructura

- Docker Compose para el orquestador, PostgreSQL y dashboard.
- No incorporar Redis, RabbitMQ ni Kafka inicialmente.
- Los workers no deben conectarse directamente a PostgreSQL.

Estas tecnologías son una propuesta inicial. Justificar cualquier cambio.

## 5. Patrón de excavación

El usuario definirá manualmente las coordenadas del volumen dentro de Minecraft y posteriormente las ingresará en el dashboard.

Características:

- Volumen rectangular configurable.
- Dimensiones horizontales iniciales de 128 × 128.
- Altura configurable mediante las coordenadas iniciales y finales.
- Excavación top-to-bottom.
- Capas horizontales de 3 bloques de altura.
- Limpiar completamente el volumen, incluyendo bloques distintos de stone.
- Respetar estrictamente los límites configurados.
- Permitir una última capa de altura inferior a 3 cuando corresponda.
- Verificar que cada capa está completa antes de avanzar a la siguiente.

Una capa completa de 128 × 128 × 3 representa 49.152 posiciones.

Evaluar diferentes patrones:

- Serpenteante.
- Pasadas de distintos anchos.
- Excavación por segmentos.
- Minimización de cambios de dirección.
- Minimización de desplazamientos improductivos.

Dividir inicialmente cada capa en sectores configurables de 16 × 16 × 3, sin considerar estas dimensiones como definitivas.

El progreso representa el volumen efectivamente despejado, no solamente el número de bloques minados.

Considerar la identidad del mundo o región junto con las coordenadas. Investigar el comportamiento de DeeperWorld antes de permitir excavaciones que atraviesen sus límites.

## 6. Workers y coordinación distribuida

Cada worker corresponde a una instancia independiente de Minecraft con el mod instalado.

El sistema debe permitir un número variable de workers.

Responsabilidades del orquestador:

- Registrar workers.
- Asignar sectores exclusivos.
- Mantener el estado global del proyecto.
- Redistribuir trabajo.
- Coordinar depósitos compartidos.
- Recibir telemetría.
- Gestionar instrucciones y alertas.
- Emitir órdenes de pausa, reanudación y detención.

Implementar:

- Identificador único por worker.
- Identificador de sesión.
- Heartbeats.
- Leases de asignación.
- Generaciones de asignación para fencing.
- Instrucciones idempotentes.
- Confirmaciones de recepción.
- Reconciliación después de desconexiones.

Una asignación antigua no debe poder modificar el estado persistido de una asignación nueva.

Ante pérdida de comunicación o expiración del lease, el worker debe detener el trabajo local.

El fencing de PostgreSQL protege el estado del orquestador, pero no puede impedir directamente acciones dentro de Minecraft. Por tanto, antes de redistribuir un sector, verificar que el worker anterior se ha detenido y reconciliar el estado real del terreno.

## 7. Integración con Baritone

Preferir un mod independiente de Fabric que utilice la API pública de Baritone.

Investigar y reutilizar:

- ICustomGoalProcess.
- IMineProcess.
- IBuilderProcess.
- IBaritoneProcess.

Baritone debe encargarse principalmente de navegación, selección de herramientas y ejecución de acciones compatibles.

La lógica de planificación, logística, coordinación y seguridad debe pertenecer al proyecto.

Evitar mantener un fork propio de Baritone salvo que las pruebas demuestren que resulta necesario.

No permitir que diferentes componentes controlen simultáneamente los movimientos del jugador.

## 8. Generación y recolección de minerales

Implementar un sistema reactivo de detección de minerales.

- Detectar cambios de bloques y minerales generados.
- Mantener una cola de minerales pendientes.
- Evitar duplicados.
- Identificar objetos de minerales caídos al suelo.
- Priorizar la recolección de objetos valiosos.
- Evitar perder minerales durante desplazamientos.
- Evaluar extracción inmediata frente a procesamiento por lotes.

Los minerales ya caídos al suelo tienen prioridad sobre continuar minando stone.

No volver a minar innecesariamente bloques colocados como reparación.

Coordinar la extracción de minerales cercanos a sectores pertenecientes a otros workers para evitar conflictos.

## 9. Reparación del terreno

El material de reparación será configurable. Para el proyecto inicial será stone.

Reglas:

- Mineral dentro de la capa que se está excavando: extraer sin rellenar.
- Mineral en capas futuras: reparar temporalmente cuando corresponda, especialmente si es necesario conservar el suelo.
- Mineral fuera del volumen de excavación: extraer únicamente dentro de los límites de reparación autorizados y rellenar el hueco.

Mantener una reserva configurable de bloques de reparación.

Registrar reparaciones pendientes y verificar su finalización.

No considerar las reparaciones temporales de capas futuras como progreso definitivo.

## 10. Inventario y mochilas

El servidor de referencia dispone de mochilas implementadas como shulker boxes accesibles mediante clic derecho desde el inventario o la hotbar.

Las mochilas utilizadas por el worker estarán específicamente designadas para el trabajo.

Implementar un adaptador para este comportamiento de inventario.

Responsabilidades:

- Detectar mochilas disponibles.
- Consultar y verificar su contenido.
- Almacenar materiales según categoría.
- Reservar espacio para minerales.
- Gestionar herramientas, pociones y comida.
- Mantener una reserva de bloques para reparar.
- Confirmar transferencias mediante el estado autoritativo del inventario.

No asumir que una operación de inventario se completó hasta verificarla.

## 11. Depósitos y logística

Permitir configurar desde el dashboard:

- Área o lista de contenedores para stone.
- Área o lista de contenedores para minerales y materiales secundarios.
- Depósito de pociones.
- Depósito de alimentos.
- Depósito de herramientas, si corresponde.
- Estación de espera.
- Zonas seguras.

Permitir múltiples cofres o contenedores por categoría.

Los workers deben:

- Detectar capacidad disponible.
- Desplazarse a los depósitos.
- Depositar materiales.
- Reabastecerse.
- Regresar a su sector.
- Evitar conflictos al acceder a contenedores compartidos.

### Política de saturación

1. Utilizar el inventario y las mochilas disponibles.
2. Depositar materiales cuando corresponda.
3. Si el almacenamiento de stone está saturado, permitir descartar stone excedente.
4. Mantener la reserva necesaria para reparaciones.
5. Priorizar minerales sobre stone.
6. Priorizar minerales caídos al suelo.
7. Nunca descartar minerales automáticamente.
8. Si existe saturación absoluta y no es posible continuar de manera segura, detener el worker y registrar una alerta.

## 12. Gestión de pociones

Las pociones de Haste II duran 180 segundos.

Implementar un PotionManager.

- Detectar pociones válidas.
- Monitorear efectos activos.
- Monitorear duración restante.
- Seleccionar momentos eficientes de consumo.
- Evitar consumir una poción antes de desplazamientos largos.
- Acceder al depósito compartido de pociones.
- Gestionar botellas vacías.
- Medir el aprovechamiento de cada poción.

Las pociones son una optimización, no un requisito obligatorio.

Si no quedan pociones:

- Registrar un evento, evitando alertas repetitivas innecesarias.
- Continuar trabajando sin Haste II.
- Reanudar su utilización cuando exista disponibilidad.

## 13. Gestión de herramientas

Investigar las capacidades de Baritone:

- autoTool.
- itemSaver.
- itemSaverThreshold.
- allowInventory.
- preferSilkTouch.
- considerPotionEffects.

Verificar estos parámetros específicamente en la versión de Baritone utilizada.

Complementar con:

- Monitoreo de durabilidad.
- Prevención de roturas.
- Selección de herramientas apropiadas.
- Estrategias configurables para Silk Touch y Fortune.
- Reemplazo y reparación cuando corresponda.
- Reabastecimiento desde depósitos si están definidos.

El mecanismo exacto de reparación y reemplazo debe determinarse durante la implementación.

## 14. Optimización de instaminado y latencia

La conexión de referencia tiene aproximadamente 245 ms RTT.

Con Haste II y un pico apropiado con Eficiencia V, es posible realizar instaminado de stone.

El límite teórico normal a 20 TPS es de aproximadamente 20 bloques por segundo.

Investigar:

- Predicción de cambios de bloques del cliente.
- Confirmaciones de secuencias.
- Diferencias entre estados predichos y autoritativos.
- Comportamiento de Baritone durante el instaminado.
- Impacto del parpadeo observado.
- Diferencias entre Vanilla, Paper y Cartridge.
- Efectos adicionales de HiddenOre u Orey.
- Latencia y jitter.

Utilizar interacciones normales de Minecraft, sin manipular las validaciones del servidor.

Baritone dispone de un parámetro blockBreakSpeed que, según su documentación, no introduce el mismo retraso en roturas instantáneas. Verificar su implementación real antes de modificarlo.

No asumir que el ping necesariamente limita la velocidad efectiva de minado.

## 15. Benchmark

Implementar primero un módulo independiente de diagnóstico y benchmarking.

Preparar los siguientes entornos, según disponibilidad de versiones compatibles:

- Vanilla 1.21.11.
- Paper 1.21.11.
- Cartridge 1.21.11.
- Cartridge con plugin de generación de minerales.

Simular conexiones con:

- 0 ms.
- 100 ms.
- 245 ms.
- 350 ms.
- Diferentes niveles de jitter.

Comparar:

- Minado vanilla sin Haste II.
- Minado vanilla con Haste II.
- Baritone sin Haste II.
- Baritone con Haste II.
- Controladores experimentales de minado.
- Distintos patrones de excavación.

Realizar al menos tres repeticiones por escenario y utilizar condiciones comparables.

Aprovechar sesiones completas de 180 segundos para medir el rendimiento por poción.

Rendimiento teórico:

| Bloques/s | Bloques por poción |
|---:|---:|
| 5 | 900 |
| 10 | 1.800 |
| 15 | 2.700 |
| 20 | 3.600 |

No presentar estimaciones teóricas como resultados experimentales.

## 16. Seguridad y mobs

Investigar los sistemas de mobs personalizados de Mine in Abyss, incluyendo Geary, MythicMobs y sus configuraciones públicas.

Implementar un ThreatMonitor basado en las entidades observables por el cliente.

Clasificar, cuando sea posible:

- Mobs pasivos.
- Mobs dóciles.
- Mobs hostiles.
- Mobs desconocidos.

No asumir que el tipo vanilla identifica correctamente un mob personalizado.

Detectar amenazas dentro y alrededor del sector de trabajo.

### Política ante amenazas

- Si aparece una amenaza relevante, suspender o evitar el trabajo inseguro.
- Si el worker recibe daño de un mob, retirarse inmediatamente a una zona segura.
- Registrar el incidente.
- Permanecer esperando mientras persista la amenaza.
- Si la amenaza continúa durante más de 5 minutos, enviar una alerta.
- Cuando desaparezca, verificar que la zona sea segura y reanudar automáticamente.
- Utilizar umbrales configurables para evitar oscilaciones entre retirada y reanudación.

No implementar combate automatizado como parte del alcance inicial.

### Muerte

Si el worker muere:

1. Registrar la muerte.
2. Respawnear.
3. Intentar regresar a la estación de espera configurada.
4. Notificar al operador.
5. Permanecer detenido hasta recibir instrucciones manuales.

Si no se puede alcanzar la estación de espera de forma segura, detenerse y emitir una alerta adicional.

### Otras condiciones

- Monitorear salud.
- Gestionar hambre y alimentos.
- Considerar lava, agua y caídas.
- Considerar la maldición del abismo.
- Considerar las modificaciones de física de Cartridge.
- Detectar imposibilidad de alcanzar un objetivo.
- No asumir que las mecánicas vanilla de prevención de daño funcionan en el entorno de referencia.

## 17. Orquestación interna del worker

Implementar una máquina de estados jerárquica o arquitectura equivalente.

Prioridades generales:

1. Emergencias, retirada y muerte.
2. Salud, alimentación y preservación de herramientas.
3. Recolección de minerales caídos.
4. Reparaciones necesarias para la seguridad.
5. Extracción de minerales.
6. Gestión de inventario y depósitos.
7. Reabastecimiento y consumo de pociones.
8. Excavación general.

Permitir interrupciones seguras y persistir suficiente información para reanudar tareas.

Estados orientativos:

- IDLE.
- WAITING_FOR_ASSIGNMENT.
- NAVIGATING.
- MINING.
- COLLECTING_ORES.
- REPAIRING.
- DEPOSITING.
- RESTOCKING.
- CONSUMING_POTION.
- EATING.
- RETREATING.
- WAITING_FOR_SAFETY.
- STORAGE_SATURATED.
- DEAD.
- WAITING_FOR_OPERATOR.
- PAUSED.
- DISCONNECTED.
- ERROR.

## 18. Persistencia

PostgreSQL será la fuente de verdad del estado global.

Entidades orientativas:

- projects.
- excavation_regions.
- excavation_layers.
- excavation_sectors.
- workers.
- worker_sessions.
- task_assignments.
- worker_events.
- worker_commands.
- storage_locations.
- storage_reservations.
- metric_samples.
- configuration_revisions.

Persistir:

- Estado del proyecto.
- Sectores pendientes, asignados y completados.
- Progreso verificado.
- Instrucciones pendientes.
- Reparaciones pendientes.
- Eventos importantes.
- Configuraciones.
- Métricas agregadas.

Evitar realizar una escritura en PostgreSQL por cada bloque minado.

Procesar la telemetría de alta frecuencia en memoria y persistir agregaciones periódicas.

Garantizar concurrencia segura en asignaciones y operaciones compartidas.

## 19. Comunicación

Utilizar un protocolo versionado de comunicación entre workers y orquestador.

Mensajes orientativos:

- WorkerRegistered.
- Heartbeat.
- TaskAssigned.
- TaskAcknowledged.
- TaskProgress.
- TaskCompleted.
- WorkerStateChanged.
- InventoryUpdated.
- StorageSaturated.
- PotionUnavailable.
- ThreatDetected.
- ThreatPersisted.
- ThreatCleared.
- WorkerDeath.
- CommandIssued.
- CommandAcknowledged.
- MetricsBatch.

Considerar:

- Identificadores únicos de mensajes.
- Reintentos.
- Deduplicación.
- Reconexión.
- Orden lógico de eventos.
- Generación de asignación.
- Compatibilidad entre versiones del protocolo.
- Autenticación de workers.
- Separación entre conexiones de control y procesamiento interno.

No depender de recibir instrucciones del orquestador por cada bloque minado.

El worker debe ejecutar sus tareas localmente, teniendo autonomía limitada por su asignación y las reglas de seguridad.

## 20. Dashboard

Desarrollar una interfaz web de gestión.

### Proyectos

- Crear proyectos.
- Ingresar las coordenadas del volumen.
- Configurar altura, tamaño de capa y sectores.
- Visualizar progreso global.
- Visualizar capas y sectores.
- Pausar, reanudar y detener proyectos.

### Workers

- Estado actual.
- Posición reportada.
- Sector asignado.
- Salud.
- Hambre.
- Durabilidad.
- Haste II restante.
- Capacidad de inventario.
- Estado de conexión.
- Pausa, reanudación y detención individual.

### Logística

- Configuración de áreas de almacenamiento.
- Contenedores específicos.
- Depósitos de pociones.
- Depósitos de alimentos.
- Depósitos de herramientas.
- Estación de espera.
- Zonas seguras.
- Visualización de saturación.

### Métricas

- Bloques minados por segundo y minuto.
- Volumen despejado.
- Rendimiento por worker.
- Rendimiento global.
- Bloques minados por poción.
- Pociones consumidas.
- Tiempo efectivo de trabajo.
- Tiempo de desplazamiento.
- Tiempo dedicado a depósitos.
- Latencia.
- Estimación de tiempo restante.

### Alertas

- Ataques.
- Amenazas persistentes.
- Muerte de workers.
- Falta de pociones.
- Falta de comida.
- Herramientas próximas a romperse.
- Saturación de depósitos.
- Desconexiones.
- Errores de navegación.
- Tareas estancadas.

## 21. Arquitectura del código

Organizar el proyecto como un repositorio con componentes independientes.

- worker-core
- minecraft-adapter
- baritone-adapter
- mining-benchmark
- communication-client
- orchestrator
- dashboard
- database
- contracts
- infrastructure
- tests
- documentation

Componentes conceptuales del worker:

- MiningOrchestrator.
- MiningRegionPlanner.
- InstantMiningController.
- OreTracker.
- TerrainRepairManager.
- PotionManager.
- ToolManager.
- InventoryManager.
- BackpackAdapter.
- StorageManager.
- FoodManager.
- ThreatMonitor.
- SafetyManager.
- MetricsCollector.
- WorkerCommunicationClient.

Separar la lógica de dominio de las APIs dependientes de Minecraft.

Utilizar adaptadores para facilitar futuras actualizaciones de versión.

Evitar dependencias innecesarias y abstracciones prematuras.

## 22. Roadmap

### Fase 1: Investigación

- Revisar código de Baritone.
- Revisar los plugins de Mine in Abyss.
- Investigar las mochilas.
- Investigar los mobs personalizados.
- Analizar las actualizaciones de bloques y predicción del cliente.

### Fase 2: Instrumentación

- Mod de diagnóstico pasivo.
- Registro de actividad de minado.
- Exportación de métricas.
- Preparación de servidores locales de pruebas.

### Fase 3: Benchmark

- Pruebas de latencia.
- Pruebas de instaminado.
- Pruebas de patrones de excavación.
- Medición de aprovechamiento de Haste II.

### Fase 4: Worker individual

- Excavación por sectores.
- Gestión de minerales.
- Reparación.
- Pociones.
- Herramientas.
- Mochilas.
- Logística.
- Seguridad.

### Fase 5: Orquestación distribuida

- Backend.
- PostgreSQL.
- Protocolo de comunicación.
- Registro de workers.
- Leases y fencing.
- Distribución y recuperación de tareas.

### Fase 6: Dashboard

- Configuración de proyectos.
- Control de workers.
- Visualización de progreso.
- Métricas.
- Alertas.

### Fase 7: Validación

- Pruebas con varios workers.
- Desconexiones.
- Fallos del orquestador.
- Saturación.
- Pérdida de herramientas.
- Amenazas y muerte.
- Ejecuciones prolongadas.
- Optimización de rendimiento.
- Pruebas de actualización de versión.

## 23. Instrucciones para el desarrollo

Actúa como un ingeniero de software senior especializado en sistemas distribuidos, Minecraft modding y optimización de rendimiento.

Prioriza:

- Código fuertemente tipado.
- Separación de responsabilidades.
- Composición sobre herencia.
- Mantenibilidad.
- Rendimiento medible.
- Estados e invariantes explícitos.
- Tolerancia a fallos.
- Idempotencia.
- Pruebas reproducibles.

No implementar todas las funcionalidades de inmediato.

Comenzar investigando los repositorios, verificando compatibilidad y diseñando el benchmark.

Documentar las decisiones de arquitectura y distinguir claramente entre hechos confirmados, hipótesis y resultados experimentales.

Validar cada módulo individualmente antes de integrarlo.

La primera entrega debe centrarse en el diseño técnico, la investigación del comportamiento del minado y un plan de benchmarking reproducible.
