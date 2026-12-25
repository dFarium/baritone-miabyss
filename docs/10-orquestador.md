# Parte 7: orquestador

Fecha: 2026-12-24. Programado y probado con workers simulados; sin conectar todavía con el mod. Se adelanta a la parte 6 con permiso del usuario, porque se puede probar entero **sin abrir Minecraft**, con workers simulados. Cubre la especificación §6, §18 y §19.

## Quién habla con quién

- **PostgreSQL guarda el estado de todo.** Solo el orquestador se conecta a él.
- **Los workers hablan con el orquestador** por WebSocket, nunca con la base de datos.
- El worker trabaja solo dentro de su sector: no recibe órdenes por bloque.
- .NET 10, ASP.NET Core Minimal API y **Entity Framework Core** (decisión del usuario, 2026-12-24, por seguridad; antes era SQL directo con Npgsql). Todo el acceso a datos va por LINQ, `SaveChanges` y `ExecuteUpdate`/`ExecuteDelete`: en `src/` no hay SQL escrito a mano y una prueba lo comprueba. La única excepción es el índice «un solo proyecto en marcha o en pausa», sobre una expresión, que EF no sabe declarar y va como una línea fija en la migración. El orquestador escucha solo en 127.0.0.1.
- **Concurrencia sin bloqueos explícitos.** Toda operación que decide mirando varias filas (máximo de workers activos, cierre de piso, cuota, estado del proyecto) empieza subiendo `projects.version`: ese `UPDATE` deja tomada la fila hasta el final de la transacción y lo que se lee después está al día. Tomar un sector, liberar un plazo vencido, entregar y reenviar una orden son `UPDATE` con la condición dentro, que comprueban cuántas filas afectaron. Un mensaje repetido lo detiene la clave de `inbox`. No hay reintentos automáticos.

## Unidad de trabajo

El área se divide en pisos de 5 de alto (el último, con lo que sobre) y cada piso en sectores de 16 × 16.

| Estado del sector | Significa |
|---|---|
| `pending` | Nadie lo tiene |
| `mining` | Un worker lo está excavando |
| `mined` | Excavado; falta el repaso del piso |
| `verifying` | Un worker lo repasa |
| `verified` | Sin bloques ni objetos valiosos |

1. **Solo se reparten sectores del piso abierto.** El siguiente se abre cuando todos los del actual están `verified`.
2. El repaso empieza cuando todo el piso está `mined`: la veta de un vecino puede dejar mineral donde ya se había limpiado.
3. **Si el repaso encuentra algo, el sector vuelve a `pending`** y se limpia otra vez. Nada se detiene. A la tercera vez se avisa. Al rehacerlo, sus vecinos se repasan de nuevo, por si una veta los alcanzó.
4. Se reparte de a un sector, el libre **alcanzable** más cercano al último del worker ([docs/12](12-mod-y-orquestador.md)). Quien termina antes toma el siguiente, así un worker lento frena menos a los demás.

**La rampa al fondo** ([docs/08](08-deposito.md)), si el proyecto la pide (`ramp: { side }`, guardado en `projects.ramp_side`), es un piso previo, el −1, con un solo sector (0,0) cuya caja envuelve el trazado: valen los mismos plazos, generaciones, repaso y «completo antes de bajar». Su volumen son 3 casillas por punto, no la caja. Los puntos van en la configuración (`ramp`) y no se guardan: salen del área y el lado. Programado y probado sin el juego el 2026-12-24; **sin probar en el juego**.

## Asignaciones

- Cada asignación tiene una **generación** que crece por sector. Un mensaje con una generación vieja se rechaza y no cambia nada.
- **Plazo de 10 s**, renovado con un latido cada 2 s. El worker se detiene por su cuenta a los 7 s sin respuesta, medidos con su reloj monótono.
- Vencido el plazo, el sector espera 5 s más y vuelve a `pending`. Como el worker ya se detuvo por contrato, no hay dos en el mismo sitio. Un aviso de sector terminado que llegue tarde vale mientras nadie más lo haya tomado. Si el anterior confirma que paró, no hace falta esperar.
- El que lo retoma mira el terreno real: lo ya picado no se repite.
- En la base de datos, un índice único impide dos asignaciones activas del mismo sector o del mismo worker.

## Mensajes

Sobre JSON: `v` (versión), `id` único, `seq` por sesión, `type`, `body` y, si toca, `assignment` y `generation`.

- Se reintenta con el mismo `id` hasta recibir confirmación. Un `id` repetido recibe la misma respuesta y no se aplica dos veces.
- Versión desconocida o credencial inválida: se cierra la conexión con el motivo.
- **Del worker:** `WorkerRegistered`, `Heartbeat`, `TaskAcknowledged`, `TaskProgress`, `TaskCompleted`, `WorkerStateChanged`, `DepositMade`, `WorkerStopped`, `CommandAcknowledged`.
- **Del orquestador:** `Welcome`, `Ack`, `TaskAssigned`, `CommandIssued` (pausar, reanudar, detener) y `ConfigurationChanged`.
- Los demás de §19 (amenazas, pociones, muerte, saturación) llegan con su función en la parte 6.

## Ajustes en marcha

Pedido del usuario, por si el staff pide bajar el ritmo. Se cambian por la API y el dashboard los usará después:

- **Cuántos workers trabajan.** Si sobran, terminan su sector y quedan en espera.
- **Cadencia máxima** en bloques por segundo y por worker.
- **Cuota de piedra** (34.560). El orquestador suma lo depositado y avisa cuando se llena. Puede pasarse un poco, por lo que los workers ya lleven encima.
- Cada cambio queda guardado como una revisión numerada.

## Base de datos

`projects`, `layers`, `sectors`, `workers`, `worker_sessions`, `assignments`, `commands`, `events`, `deposits`, `storage_locations`, `project_openings` (accesos que no se tocan en las paredes), `metric_samples`, `configuration_revisions` e `inbox` (mensajes ya aplicados). El progreso se guarda como mucho una vez cada 5 s por worker, nunca por bloque.

**Las pruebas usan un PostgreSQL temporal propio**, en otro puerto y con su carpeta, creado con los programas del que ya está instalado. No se toca la base de datos del usuario ni hacen falta sus claves. Para el uso real se usará la del usuario, PostgreSQL 19 en `localhost:5432` (conexión comprobada el 2026-12-24), con una base propia para el proyecto. La clave va en una variable de entorno, nunca en el repositorio.

## Cómo se prueba

Con workers simulados y un reloj controlado:

| Caso | Debe cumplir |
|---|---|
| 8 workers, varios pisos | Todo `verified`; nadie recibe un sector del piso siguiente antes del cierre |
| Uno lento | Los demás se reparten lo que queda |
| Uno se desconecta y no vuelve | Otro retoma su sector pasado el plazo, no antes |
| El desconectado vuelve tarde | Su mensaje con generación vieja se rechaza |
| Mensajes repetidos o desordenados | Se aplican una vez |
| El orquestador se cierra y se abre | Sigue donde estaba, sin sectores perdidos ni dobles |
| Bajar de 8 a 3 workers | Cinco terminan lo suyo y esperan |
| Un repaso encuentra bloques | El sector se rehace y el piso se cierra después |
| La cuota se llena | Todos reciben el aviso y nada valioso cuenta como piedra |

## Diferencias con la especificación

- **Un solo proyecto de .NET**, más el de pruebas, en vez de separar `contracts` y `database`. Se separan si otro componente los necesita.
- **Pruebas sin Docker**, para no cargar el PC. Docker Compose se añade al final de esta parte.
- Se añade `DepositMade`, que la especificación no tiene, para llevar la cuota.
