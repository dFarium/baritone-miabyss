# Parte 6: base del worker

Fecha: 2026-12-24. Implementado y probado con un worker: [resultados](resultados/2026-12-24-base-worker.md). Cubre la especificación §7 (un solo componente mueve al jugador), §17 (estados y prioridades) y §21 (dominio separado de Minecraft).

## Qué resuelve

Hasta ahora el controlador solo sabe minar de principio a fin. Para ir al depósito, beber una poción o huir, el worker debe poder **soltar la excavación, hacer otra cosa y volver sin dejar nada atrás**.

## Piezas

| Pieza | Qué hace |
|---|---|
| `Task` | Una actividad: estado, prioridad, si quiere actuar, si puede soltarse ahora y qué hace en un tick |
| `Worker` | En cada tick elige **una** tarea y solo esa actúa. Así nunca hay dos moviendo al jugador |
| `MineTask` | La excavación actual (`LaneController`), con la prioridad más baja |
| `Travel` | Lleva al jugador a un punto con Baritone, sin permiso para romper ni colocar bloques |
| `SavedState` | Lo mínimo para seguir tras un cierre del juego |

`Task` y `Worker` van en `dev.benchclient.core`, **sin importar nada de Minecraft**, con pruebas unitarias.

## Reglas

1. **Prioridades de §17**, en ese orden: emergencia, salud, minerales caídos, reparación, minerales, inventario, pociones, excavación. Solo se crean las tareas que existen.
2. Una tarea más prioritaria **espera a que la actual pueda soltarse**. La emergencia no espera.
3. La excavación puede soltarse con el jugador en el suelo, sin un bloque a medio picar, sin un rechazo por repetir y sin estar bajando por el pozo.
4. **Pausar** sigue la misma regla: detiene al jugador en cuanto es seguro. Reanudar continúa donde estaba. Pausar o reanudar dos veces no cambia nada.
5. Al soltarse, la excavación guarda su punto de trabajo. Al volver, Baritone lo lleva hasta él y la excavación sigue.
6. **Baritone solo se mueve cuando la tarea activa se lo pide.** Al soltarla o al llegar se cancela, y la siguiente tarea espera a que haya parado.
7. Tras cerrarse el juego, retoma el mismo tramo leyendo el estado guardado. Lo que falta por picar se mira en el mundo, no en el archivo.
8. El reloj de los objetos en el suelo sigue corriendo durante las interrupciones.

## Diferencias con la especificación

- **Un paquete separado, no módulos.** `worker-core` empieza como paquete dentro del mod de pruebas. Un módulo aparte se justifica cuando otro componente lo use. Sin módulo `baritone-adapter`: el controlador propio excava (ADR) y Baritone hace los traslados, por decisión del usuario del 2026-12-24.
- **Se crean solo los estados que se usan**: `MINING`, `NAVIGATING`, `WAITING`, `PAUSED`. Los demás llegan con su función.
- **Sin freno de paquetes**, por decisión del usuario del 2026-12-24. El requisito de no enviar más que un jugador normal sigue vigente y se comprueba midiendo los paquetes en cada corrida.

## Cómo se prueba

Un worker, un área de 16 × 32 × 5 y unos 3 minutos por prueba:

| Prueba | Qué hace | Debe cumplir |
|---|---|---|
| `ninguna` | Excavación normal | Mismo ritmo que antes (14,4–15,0 bloques/s) |
| `pausa` | Pausa de 15 s a mitad de un carril | Quieto y sin romper durante la pausa |
| `visita` | Va a un punto lejano ya despejado y vuelve, como un viaje al depósito | Vuelve al mismo punto y sigue |
| `corte` | Se mata el juego a mitad de un sector y se abre de nuevo | Retoma el mismo tramo |
| `visita-pausa` | Pausa de 10 s a mitad de la ida | Quieto, completa la visita y vuelve |
| `visita-corte` | Se mata el juego a mitad de la ida | Baritone vuelve al punto de trabajo guardado |

En todas: 0 bloques sin picar, 0 roturas fuera del área y 100 % de los objetos recogidos.
