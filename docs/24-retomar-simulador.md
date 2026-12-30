# Cómo retomar el simulador

Pausa del 2026-12-30 por límite de cuota de IA. **No hay paridad completa.** Borrar este documento cuando todo esté unido.

## Lo que pidió el usuario para el cierre

1. Paridad completa de las actividades del worker, comprobada ([docs/21](21-simulador.md)).
2. Avisarle con una notificación y **hacer push** de los commits. El push está pedido solo para ese momento.
3. Si es rápido, simular 1 hora como máximo, con un dataset de 1 GB como máximo, y avisarle al terminar.

Si una actividad no llega al 10 %, se le dice cuál y no se lanza la hora completa.

## Dónde está cada cosa

Todo está subido a GitHub. Las carpetas de las ramas están en `.claude/worktrees/`, solo en este PC.

| Rama | Carpeta | Contenido | Estado |
|---|---|---|---|
| `main` | raíz | Física, capa `Game`, carriles, recogida, paredes, cuerpo y rutas propias | Compila; la capa `Game` está probada en el juego |
| `sim-integra` | `integra` | `main` de entonces más contenedores, depósito y mochilas | 229 pruebas, 0 fallos. Mezcla **sin revisar**; falta repetir `simSector` y `simDeposito` |
| `sim-parametros` | `parametros` | Parámetros sin recompilar (`core/Params.java`), `simSector` con varias semillas | 185 pruebas, 0 fallos. **Sin informe del agente ni revisión** |
| `worktree-agent-a4df5e0292bf1730d` | `agent-a4df5e0292bf1730d` | Vetas por semilla, tandas, reparto (terminados) y `FullSim` con varios workers (a medias) | 190 pruebas, 0 fallos. En `FullSim`, W1 se queda clavado en x = 16,3 contra el bloque de x = 15, borde de su sector: se estaba investigando |

Las demás ramas `worktree-agent-*` ya están dentro de `sim-integra`.

## Pasos

1. Arreglar los atascos de las rutas propias al subir la rampa (abajo). No bloquea lo demás: Baritone sigue por defecto.
2. Unir `sim-integra` a `main`. Comprobar: pruebas, `simSector` (en `02-29-15` debe dar W1 2183 y W2 1818) y `simDeposito`.
3. Revisar y unir `sim-parametros`. Toca casi todos los controladores: sin archivo, los valores deben ser los de siempre.
4. Revisar y unir la rama de vetas, tandas y reparto. Cambia `OrchestratedController`, `Link` y `SimGame`. Quitar `Substitutes` y usar rutas, depósito y cuerpo reales.
5. Resolver el atasco de `FullSim`. Puede ser el mismo fallo del worker real ([atasco](resultados/2026-12-30-atasco-volver-al-carril.md)): hipótesis, sin comprobar.
6. Arreglar ese atasco en el worker y confirmarlo en el juego.
7. Comparar corridas completas, simuladas contra grabadas, por estado. Meta: menos de un 10 %.
8. Prueba de 1 minuto de la tanda, aviso, push y la hora de simulación.
9. Después: heurística por pesos con el Haste primero ([docs/23](23-heuristica.md)).

## Lo que no cuadra todavía

- **Primer sector de W1:** +19,6 % de ticks. Con 20 semillas de botín va de 1.628 a 3.488, así que una sola corrida real no basta para juzgarlo: hay que ver si la real cae dentro de lo simulado, y sumar muchos sectores. No cambiar la regla de vetas para acercarlo.
- **`mueve-carril`:** +52 % en W2.
- **`depo-cola`:** 91 y 70 ticks reales, 16 y 0 simulados con ruta recta. Repetir con las rutas propias.
- **Sin datos para comprobar:** rechazos al colocar, muerte, fuego, regeneración, maldición y reparto con 8 workers.
- **`Toss.pitch`** no encuentra inclinación con un bloque de 1 delante y la lava a la altura del suelo, pero en el juego sí tira. Sin explicar.

## Grabaciones para calibrar (`bench/runs/`, no van al repositorio)

| Corrida | Sirve para |
|---|---|
| `2026-12-30-02-29-15` | Referencia de todas las piezas |
| `2026-12-30-03-17-31` | Confirmar: las rutas ya se comprobaron con ella |
| `2026-12-30-03-26-21` | Atasco de W1 y mochilas con pan; no para tiempos |

## Rutas propias en el juego (corridas del 2026-12-30)

| Corrida | Viajes | Resultado |
|---|---|---|
| `03-47-45`, amenaza y cuarto seguro | 10 de 10 | Válida: se retiró, esperó 32 s y volvió |
| `03-35-42`, rampa de 10 de alto y depósito | 22 de 24 | Terminó el trabajo, pero **2 viajes se atascaron subiendo la rampa**. Descartada por el banco por 1 adoquín perdido de 4.575 |

**No reemplaza a Baritone todavía.** Los dos atascos son al subir: ticks 3281 a 4049, desde `452,38,-1` hacia `449,41,-1`; y 9161 a 9929, desde `455,35,-1` hacia `454,36,-1`. Recalcula la misma ruta y a la cuarta se rinde (`ATASCADO`); el worker siguió por su cuenta. Causa sin averiguar; la grabación está completa (6 de 6). No se corrió lo mismo con Baritone para comparar.

Falta también lava junto a la rampa. Órdenes, desde `bench/`:

```
npm run bench:orq -- --workers=1 --sectores=2x1 --alto=10 --deposito=2 --rampa=excavar --rutas=propias
npm run bench:orq -- --workers=1 --sectores=2x1 --deposito=1 --seguro --prueba=amenaza --rutas=propias
```

## Comandos (desde `bench-client/`, con JDK 25 y `-PbaritoneJar=<jar>`)

| Orden | Hace |
|---|---|
| `./gradlew simValida -Pcorrida=<carpeta> -Pworker=W1` | Física contra la grabación |
| `./gradlew simSector -Pcorrida=<carpeta> -Pworker=W1` | Un sector con el worker real |
| `./gradlew simDeposito -Pcorrida=<carpeta>` | Visitas al depósito (`sim-integra`) |
| `java -cp "$(cat build/sim-classpath.txt)" dev.benchclient.sim.batch.tool.Batch tanda.json salida Clase` | Tanda; formato en `Sweep` (rama de vetas) |

## Reglas que faltan pasar a docs/22

Salen de los informes de los agentes. «Leída» es del código, sin medir.

| Regla | Detalle | Estado |
|---|---|---|
| Hambre | Picar 0,005; correr 0,1 por metro; saltar 0,05 o 0,2. Al pasar de 4 baja 1 de saturación, o de comida | Grabada; saltos leída |
| Comer y beber | 32 ticks más la ida y vuelta | Grabada |
| Saturación en el cliente | Solo se actualiza junto con vida o comida, o al llegar a 0: no sirve para validar | Leída |
| Desgaste | 1 por bloque; Irrompibilidad n: probabilidad 1/(n+1) | Leída |
| Colocar | Alcance 4,5 (+1 en el servidor), sin jugadores en la casilla; los objetos no estorban | Aceptación grabada; rechazos leída |
| Lava | Un objeto desaparece al segundo tick; jugador, 4 cada 10 ticks y 15 s ardiendo | Objeto grabada; jugador leída |
| Tirar | Desde ojos − 0,3, velocidad 0,3; espera 40 ticks | Grabada (1 caso) |
| Contenedores | El cliente predice; el servidor corrige lo distinto y reenvía todo si el número de estado está atrasado | 44 de 44 ventanas iguales al final |
| Mochilas | ShulkerPacks reenvía la ventana entera tras cada guardado | Grabada |
| Rutas, ticks | Recto 3,56; diagonal 5,04; subir +4; junto a líquido +20; puerta +15 | Llano grabada; resto con pruebas sintéticas |
| Reparto | Reglas de `Engine.*.cs` | 93 de 93 líneas en 2 × 2 con 2 workers |
