# Orquestador

Reparte los sectores de una excavación entre workers conectados por WebSocket, con PostgreSQL como fuente de verdad. Diseño: [docs/10-orquestador.md](../docs/10-orquestador.md).

Requiere .NET 10 y PostgreSQL. Escucha solo en 127.0.0.1.

## Arrancar

Con una base de datos vacía ya creada (las migraciones se aplican solas al arrancar; no hace falta `dotnet-ef`):

```powershell
$env:ORCHESTRATOR_DB = "Host=127.0.0.1;Port=5432;Database=orchestrator;Username=...;Password=..."
$env:ORCHESTRATOR_PORT = "5280"   # opcional
dotnet run --project src/Orchestrator
```

**Dashboard:** compílalo una vez (`npm ci; npm run build` en `../dashboard`), arranca el orquestador y abre http://127.0.0.1:5280. Busca `dashboard/dist` subiendo desde su carpeta; otra ruta, con `ORCHESTRATOR_DASHBOARD`. Sin compilar, la API funciona igual y `/` explica cómo hacerlo.

Una base creada por una versión anterior a Entity Framework no se puede reutilizar: hay que empezar con una vacía.

**Acceso a datos:** Entity Framework Core. El modelo está en `src/Orchestrator/Db/` y las migraciones en `Db/Migrations/`; EF no registra consultas, parámetros ni la cadena de conexión. Para cambiar el esquema (solo quien desarrolla): `dotnet tool install dotnet-ef --tool-path <carpeta> --version 10.0.15` y `dotnet-ef migrations add <nombre> --project src/Orchestrator -o Db/Migrations`.

## Simulador

Workers falsos con reloj real, para ver el dashboard sin Minecraft. Solo se conecta a 127.0.0.1.

```powershell
dotnet run --project tools/Simulator -- --workers=8 --puerto=5280 --velocidad=8 --repasos-con-bloques=1
```

Cada worker excava a la cadencia del proyecto multiplicada por `--velocidad` y deposita la piedra, así que la cuota avanza. Con el simulador en marcha, en su consola: `desconectar 2`, `conectar 2`, `repaso` (el próximo repaso encontrará bloques) y `salir`. Cada arranque da de alta workers nuevos; los anteriores quedan como desconectados.

## API

| Método y ruta | Qué hace |
|---|---|
| `POST /projects` | Crea un proyecto: `name`, `box {min, max}` (inclusivos) y, opcionales, `storage[]`, `layerHeight` (5), `sectorSize` (16), `activeWorkers` (8), `maxBlocksPerSecond` (20), `stoneQuota` (34560, cuenta solo `stone`), `cobbleQuota` (34560, solo `cobblestone`) y `server` (servidor de destino; debe estar en la lista). Categorías de `storage`: `stone`, `valuables`, `potions`, `food`, `tools`, `crafting` (mesa de trabajo donde se compactan los minerales antes de guardar: `chest` es la mesa; una como mucho; ver `docs/14`) y `lava` (estación donde se destruye la piedra sobrante: `chest` es la casilla de la lava; una como mucho y solo con algún `stone`; ver `docs/08`) y `safe` (cuarto seguro, de 1 a 8 entradas, una por sitio: `stand` es donde espera el worker y `chest` se ignora, así que se pone igual a `stand`; ver `docs/16`) |
| `GET /projects` | Lista: id, nombre, estado y fecha |
| `GET /projects/{id}` | Configuración, progreso por piso y sector, y avisos |
| `POST /projects/{id}/start`, `pause`, `resume`, `stop` | Solo puede haber un proyecto en marcha o en pausa |
| `PUT /projects/{id}/config` | `activeWorkers`, `maxBlocksPerSecond`, `stoneQuota`, `cobbleQuota`; cada cambio es una revisión. La configuración lleva lo depositado y si está llena cada una (`stoneReached`, `cobbleReached`); `quotaReached` y el aviso `quota_reached` son de las dos llenas. También `storage`, `openings` y `server`, solo sin iniciar o en pausa (409 si no): reemplazan la lista entera; un `server` vacío lo quita. El área, los tamaños y la rampa no se cambian |
| `GET /servers`, `POST /servers` (`{address}`), `DELETE /servers/{address}` | Servidores de destino permitidos, `host` o `host:puerto` (sin IPv6), en minúsculas. `127.0.0.1` está siempre y no se quita; tampoco el que use un proyecto sin terminar |
| `POST /workers` | `{name}`. Devuelve el token **una sola vez** |
| `POST /workers/{id}/reactivate` | Devuelve al trabajo a un worker que murió (409 si no lo está). Las alertas de los workers son `worker_dead`, `threat_persists`, `dead_stranded`, `no_potions`, `no_food`, `no_pick`, `storage_full` y `wrong_server` |
| `GET /workers` | Estado, conexión y asignación de cada worker |
| `/hub/dashboard` | SignalR: envía `state` (estado completo) al conectar y cuando cambia, como mucho una vez por segundo; `unavailable` si no puede leer la base |
| `/ws/worker` | WebSocket de los workers, con `Authorization: Bearer <token>` |

La API no pide credencial: confía en los programas de este PC. De los navegadores solo se admite la página que sirve el propio orquestador: 403 a cualquier otro `Origin` (también en el hub y en el WebSocket) y 400 a un `Host` que no sea `127.0.0.1` o `localhost`. No hay CORS.

## Lo que debe cumplir un worker

Hay un ejemplo de cada mensaje en `contracts/v1/`.

1. El primer mensaje es `WorkerRegistered`. La respuesta `Welcome` manda: si trae una asignación, se sigue esa; cualquier otra que tuviera se suelta y se confirma con `WorkerStopped`. Después llegan las órdenes pendientes.
2. `Heartbeat` cada 2 s, **también sin trabajo** (a quien calla más de 10 s no se le asigna nada). Con asignación, lleva `assignment` y `generation`. Puede llevar `status` (`Heartbeat.status.json`): `position`, `health` y `food` (0 a 20) y `freeSlots`; opcionales `hasteSeconds`, `pickDurability` (% del pico más gastado de la barra), `potions`, `foodItems` y `packFreeSlots`. Fuera de rango se rechaza el latido entero. El orquestador solo guarda el último en memoria y lo muestra mientras el worker está conectado.
3. Si pasan 7 s sin confirmación, contados desde que **envió** el último mensaje confirmado, se detiene solo.
4. Un mensaje sin `Ack` se reintenta con el mismo `id`. Tras reconectar, **primero lo pendiente y después el primer latido**: hasta ese latido no recibe trabajo nuevo. Un `TaskCompleted` atrasado vale mientras nadie más haya tomado el sector.
5. Un `Ack` con `rejected` sobre su asignación (`stale_assignment`, `lease_expired`, `project_stopped`) significa soltarla y enviar `WorkerStopped`.
6. `TaskAssigned` puede llegar en cualquier momento, incluso antes del `Ack` de la tarea anterior, y puede repetir la de la bienvenida.
7. Una orden sin `CommandAcknowledged` se repite cada 5 s con el mismo `id`.
8. En un repaso, `TaskCompleted` lleva `clean`: `false` si encontró algo.
9. Un aviso va en `alert` de `WorkerStateChanged`, una vez por causa hasta que desaparezca. El aviso genérico de `WAITING_FOR_OPERATOR` no se añade si llega junto a `no_food`, `no_pick`, `storage_full` o `wrong_server`, o si el worker dio uno de esos en los últimos 60 s.
10. Si `config.server` llega y el juego está en otro (se compara el host, y el puerto solo si se indica), el worker no excava ni se mueve: espera con `wrong_server` y sigue solo al coincidir. Aparte de esto, el mod solo actúa en 127.0.0.1.

## Reparto

- Solo se asignan sectores **alcanzables**: tras excavar, el worker queda en un pozo de 5. Quien aún no bajó al piso abierto puede tomar cualquiera; quien ya está en él, el suyo o uno que toque por un lado lo excavado que conecta con el suyo. Si no hay ninguno, espera.

- Volver a excavar un sector con el piso en repaso obliga a repasar otra vez sus vecinos.
- Al arrancar con asignaciones abiertas (un reinicio a mitad) espera 10 s antes de repartir, para que los workers entreguen lo que terminaron.

## Probar

Desde esta carpeta (usa su `global.json`):

```powershell
dotnet test --solution Orchestrator.slnx
```

Las pruebas crean con `initdb` un PostgreSQL temporal en el directorio temporal del sistema, en un puerto libre, y lo borran al terminar; no tocan ninguna base existente. Buscan los programas en `C:\Program Files\PostgreSQL\19\bin`; otra ruta se indica con `ORCHESTRATOR_TEST_PGBIN`. Si se mata el proceso de pruebas a la fuerza, puede quedar un servidor y una carpeta `orch-pg-*` en `%TEMP%`.

### Con el mod de verdad

`ModTests.cs` lanza como procesos Java la conexión y las decisiones de `bench-client` con una excavación simulada (`src/test/java/.../sim/SimMain.java`), sin Minecraft. Sin la variable `ORCHESTRATOR_MOD_CLASSPATH` esas pruebas se omiten:

```powershell
# En ../bench-client, con el jar de Baritone que descarga el runner
./gradlew simClasspath -PbaritoneJar=<ruta absoluta>
# En esta carpeta
$env:ORCHESTRATOR_MOD_CLASSPATH = Get-Content ../bench-client/build/sim-classpath.txt
dotnet test --solution Orchestrator.slnx
```

Usa el `java` de `JAVA_HOME` (Java 25). Usan el reloj real, así que tardan lo que tarden sus plazos.

### Guardar las pruebas como evidencia

```powershell
$env:ORCHESTRATOR_EVIDENCE_DB = "Host=127.0.0.1;Port=5432;Username=postgres;Password=..."
dotnet test --solution Orchestrator.slnx
Remove-Item Env:ORCHESTRATOR_EVIDENCE_DB
```

En vez del servidor temporal usa ese, con un usuario que pueda crear bases. Todo va a `mining_orchestrator_pruebas` (se crea si falta). Cada prueba con datos escribe en un esquema propio (`c<corrida>_<fecha>_<hora>_<prueba>`) que **no se borra**; no se toca ninguna otra base ni esquema. Las tablas `public.corridas` y `public.casos` resumen qué pasó. Las fechas dentro de los esquemas son del reloj simulado (2027); las de `corridas`, reales.

```sql
-- Corridas, de la más nueva a la más vieja. Sin fin: se cortó y está incompleta.
SELECT id, inicio, fin, left(commit_git, 8), cambios_sin_guardar, total, pasaron, fallaron FROM corridas ORDER BY id DESC;

-- Casos de la última corrida que no pasaron, con su error y dónde mirar los datos.
SELECT nombre, resultado, esquema, error FROM casos
WHERE corrida_id = (SELECT max(id) FROM corridas) AND resultado <> 'paso';

-- Datos de un caso: sustituir por el esquema que figure en casos.
SELECT s.ix, s.iz, s.status, a.worker_id, a.generation, a.kind, a.end_reason
FROM c1_20261224_120000_nombre.assignments a JOIN c1_20261224_120000_nombre.sectors s ON s.id = a.sector_id ORDER BY a.id;
```
