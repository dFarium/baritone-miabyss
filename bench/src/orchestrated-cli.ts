import { createHash } from "node:crypto";
import { readdirSync, rmSync } from "node:fs";
import { appendFile, copyFile, mkdir, readFile, writeFile } from "node:fs/promises";
import { basename, join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { ensureArtifact } from "./artifacts.ts";
import { backpackCommands, MAX_PACKS, readPacks, type PackState } from "./backpacks.ts";
import { ClientChannel } from "./channel.ts";
import { checkRecording, describe, type Report } from "./check-recording.ts";
import { compress, environment, exportDispatch, jarHashes, zoneCommands } from "./recording-files.ts";
import { measureRtt, type RttSummary } from "./rtt.ts";
import { BARITONE, BENCH_DIR, flag, PORTS } from "./config.ts";
import { buildAll, buildBackpacks, CLIENT_DIR, clientCommand, configureClient, WATCHER_OPTIONS, gradle, installPlugin } from "./gradle.ts";
import { countItems, DRAINED, FORTUNE_PICKAXE, PICKAXE, SILK_PICKAXE } from "./kit.ts";
import { watchMemory } from "./memory.ts";
import { countCommands, emptyCommands, FILLER, fillerCommands, nicheSite, type NicheChest } from "./niche.ts";
import { chestSlotQuery, readPick, pickItem, PICK_TYPES, playerSlotQuery, restockCommands, startDamage, toolChestCommands, traps,
  type PickItem, type PicksData } from "./picks.ts";
import { parseClear, type ClientTick, type ItemCounts, type PluginSummary, type ServerEvent } from "./metrics.ts";
import { PROFILES, startNetwork } from "./network.ts";
import { BREAD, COUNTED, foodChestCommands, HASTE_POTION, potionChestCommands, START_FOOD, type Counted, type SuppliesData } from "./supplies.ts";
import { BASIN_DEPTH, BLOCKS, evaluateOrchestrated, interrupts, joinSummaries, LAYER, ORCHESTRATED_TESTS, orchestratedTerrain, parseSectors, SECTOR, TOLERANCE_AFTER_MS, TOLERANCE_BEFORE_MS,
  STONES, type AssignmentRow, type OrchestratedTest, type RampData, type SectorRow, type StorageData, type WallsData } from "./orchestrated.ts";
import { buildOrchestrator, launchSim, startStack, type Stack } from "./orchestrator-stack.ts";
import { launch, waitForExit, type ManagedProcess } from "./process.ts";
import { inRoom, removeThreat, safeRoom, summonThreat, THREAT_MODELS, THREAT_SECONDS, type SafetyData } from "./safe.ts";
import { findJava, startServer, type BenchServer } from "./server.ts";
import { gameCommand, MAX_WORKERS, watcherCommand } from "./team.ts";
import { countSolid, fill, parseTest, prepareTerrain, prepareWorld, TOP_Y, volume, type Vec3 } from "./terrain.ts";
import { inBox, ORES, wallCells, wallsSite } from "./walls.ts";
import { cellKey, RAMP_FLUIDS_MIN_HEIGHT, rampBoxes, rampCells, rampFluids, rampNiche, rampSupports } from "./ramp.ts";
import { parseVariant, variantDir } from "./variants.ts";

/**
 * Workers con el controlador `orquestado` contra el orquestador real (docs/12).
 * Uso: --workers=1 --sectores=2x1 [--alto=5] [--prueba=ninguna|corte|orquestador|relevo|cofre-lleno|cofres-llenos|paredes|rampa-fluidos|sin-picos|correccion|reinicio]
 * `reinicio` (con --arranque, 1 worker y dos sectores o más): a mitad del segundo sector apaga el servidor con `stop` y
 * lo vuelve a arrancar con el mismo mundo; el worker debe volver solo y terminar.
 * `correccion` (con --deposito=2, 1 worker): a mitad del segundo sector pausa, quita el primer cofre de piedra y pone
 * otro servidor de destino: no debe romper nada y avisa una vez; al corregirlo sigue y usa el segundo cofre (docs/13).
 * [--deposito=N] [--paredes] [--compactar] [--mochilas=N]
 * [--rep=1] [--segundos=tope] [--rampa=existe|excavar] [--lado=north|south|east|west]. `--rampa`: rampa por el lado norte y, con `--deposito`, los cofres
 * a su final, en el fondo (admite varios pisos). `existe` la talla antes de empezar; `excavar` la hace un worker.
 * `--paredes`: se saca el mineral de las paredes y se parchan; `--prueba=paredes` lo implica
 * y pone antes los casos (1 worker, 1x1, alto 5).
 * `--deposito=N`: N cofres dobles por categoría en un nicho de la pared; sin vaciado por RCON. Solo en el juego y con un piso.
 * `--picos=2`: cada worker lleva un pico de Toque de seda y otro de Fortuna III; sin la opción, uno sin Toque de seda.
 * `--cuota=N` (con `--deposito`): cuota de N piedras y estación de lava junto a los cofres, donde se destruye la que
 * sobra. Solo sin `--prueba` o con `cofres-llenos` (ahí, sin llegar a la cuota, la piedra va a la lava y nadie espera).
 * La cuota es de lo que da el pico: `cobblestone` con uno y `stone` con `--picos=2`, donde `--cuota-cobble=N` fija la otra.
 * `--recambio=N` (con `--picos=2` y `--deposito`): cofre `tools` con N picos nuevos de cada tipo y N dañados que no deben
 * tomarse; los del worker se gastan (Irrompibilidad III) y piden recambio a mitad del sector (ver `picks.ts`).
 * `sin-picos` (con `--recambio=0`, 1 worker): no hay recambio; el worker espera al operador sin romper nada y unos 20 s
 * después se le repone.
 * `--compactar` (con `--deposito`): mesa de trabajo junto a los cofres; los minerales se guardan en bloques (docs/14).
 * `--mochilas=N` (1 a 9, con `--deposito`): instala ShulkerPacks y cada worker lleva N cajas de shulker con nombre
 * (docs/17). Es válida si acaban vacías, hubo menos viajes que sectores excavados y se guardó sin viajar.
 * `--pociones=N` (con `--deposito`): sin efecto de prisa; cofre `potions` con N de prisa II y una trampa, y el worker
 * empieza con 1 (con N=0, ninguna: un solo aviso y más lento).
 * `--mirar`: abre además un juego en modo espectador, `Mirador`, para ver a los workers. Se cierra al terminar.
 * `--comida=N` (con `--deposito`): el worker empieza con el hambre en 10 y sin saturación; cofre `food` con N panes y
 * carne podrida de trampa.
 * `rampa-fluidos` (con --rampa=excavar, 1 worker y --alto=16 o más): pone en roca pegada a la rampa agua y lava, al
 * lado y encima, y quita un apoyo. `corte` con --rampa=excavar mata el juego a la mitad de las roturas de la rampa.
 * `relevo` (con --workers=2): W2 no recibe trabajo hasta que, cortado W1, su sector a medias queda libre.
 * `--seguro` (con `--deposito` y sin `--rampa`): cuarto seguro junto al nicho, con puerta y un sitio por worker (docs/16).
 * `amenaza` e `inofensivo` (con --seguro y 1 worker): a mitad del segundo sector aparece 20 s el modelo de un mob sobre
 * el worker; del primero debe retirarse y volver tras 30 s de calma, y al segundo no debe hacerle caso.
 * `muerte` (con --seguro y 2 workers): se mata a W1 a mitad de su sector; W2 termina, W1 acaba en el cuarto sin
 * trabajar y el banco lo reactiva por la API.
 * Con --ensayo no abre Minecraft: usa `SimMain` como cliente, para probar el montaje.
 * `--arranque`: los clientes se abren como un juego normal, sin `bench.control` y con su `config/worker.json` (docs/18).
 * No hay ticks del cliente: se juzga con el servidor, el mundo y el orquestador.
 * Cada corrida se graba entera (docs/20-grabacion.md) y se comprueba al cerrarla; `--sin-grabacion` lo apaga, para
 * medir lo que cuesta.
 * `--rutas=propias`: los caminos largos los hace el buscador propio del mod (docs/22) en vez de Baritone.
 */
const count = Number(flag("workers") ?? 1);
if (!Number.isInteger(count) || count < 1 || count > MAX_WORKERS) throw new Error(`--workers debe estar entre 1 y ${MAX_WORKERS}`);
const { columns, rows } = parseSectors(flag("sectores") ?? "2x1");
const height = Number(flag("alto") ?? LAYER);
if (!Number.isInteger(height) || height < 1 || height > 40) throw new Error("--alto debe estar entre 1 y 40");
const test = (flag("prueba") ?? "ninguna") as OrchestratedTest;
if (!ORCHESTRATED_TESTS.includes(test)) throw new Error(`--prueba debe ser ${ORCHESTRATED_TESTS.join(", ")}`);
if (test === "relevo" && count !== 2) throw new Error("--prueba=relevo necesita --workers=2");
const repeats = Number(flag("rep") ?? 1);
const rehearsal = process.argv.includes("--ensayo");
const startup = process.argv.includes("--arranque");
/** Quién hace los caminos largos en el mod; sin indicarlo, Baritone. */
const routes = flag("rutas") ?? "baritone";
if (process.argv.includes("--rutas") || routes !== "baritone" && routes !== "propias") throw new Error("--rutas debe ser baritone o propias");
if (startup && rehearsal) throw new Error("--arranque es solo para el juego");
/** El ensayo no tiene servidor ni juego que grabar. */
const recording = !rehearsal && !process.argv.includes("--sin-grabacion");
/** Lo que sale de los ticks del cliente y con `--arranque` no se comprueba. */
const UNTICKED = ["viajes al depósito", "guardados en mochilas", "cambios de pico", "minerales sueltos al compactar", "paquetes y espera por worker"];
const layers = Math.ceil(height / LAYER);
const chestsPerCategory = flag("deposito") === undefined ? 0 : Number(flag("deposito"));
if (process.argv.includes("--deposito")) throw new Error("--deposito=N: falta cuántos cofres por categoría");
const rampMode = flag("rampa") ?? null;
if (rampMode !== null && rampMode !== "existe" && rampMode !== "excavar") throw new Error("--rampa debe ser existe o excavar");
if (rampMode === "existe" && !chestsPerCategory) throw new Error("--rampa=existe es para llegar a un depósito: falta --deposito=N");
if (chestsPerCategory && rehearsal) throw new Error("--deposito es solo para el juego");
if (chestsPerCategory && !rampMode && layers > 1) throw new Error("--deposito con varios pisos necesita --rampa");
const RAMP = { side: flag("lado") ?? "north" };
if (!["north", "south", "east", "west"].includes(RAMP.side)) throw new Error("--lado debe ser north, south, east o west");
if (chestsPerCategory && RAMP.side !== "north") throw new Error("--deposito solo está resuelto con la rampa por el norte");
const compacting = process.argv.includes("--compactar");
if (compacting && !chestsPerCategory) throw new Error("--compactar necesita --deposito=N");
if (process.argv.includes("--mochilas")) throw new Error("--mochilas=N: falta cuántas mochilas por worker");
const packs = flag("mochilas") === undefined ? 0 : Number(flag("mochilas"));
if (flag("mochilas") !== undefined && (!Number.isInteger(packs) || packs < 1 || packs > MAX_PACKS)) throw new Error(`--mochilas debe estar entre 1 y ${MAX_PACKS}`);
if (packs && !chestsPerCategory) throw new Error("--mochilas necesita --deposito=N");
const picks = Number(flag("picos") ?? 1);
if (process.argv.includes("--picos") || picks !== 1 && picks !== 2) throw new Error("--picos debe ser 1 o 2");
const spares = flag("recambio") === undefined ? null : Number(flag("recambio"));
if (process.argv.includes("--recambio")) throw new Error("--recambio=N: falta cuántos picos de cada tipo");
if (spares !== null && (!Number.isInteger(spares) || spares < 0 || spares > 5)) throw new Error("--recambio debe estar entre 0 y 5");
if (spares !== null && (picks !== 2 || !chestsPerCategory || height < LAYER)) throw new Error(`--recambio necesita --picos=2, --deposito=N y --alto=${LAYER} o más`);
if (test === "sin-picos" && (spares !== 0 || count !== 1)) throw new Error("--prueba=sin-picos es con --recambio=0 y --workers=1");
if (spares !== null && test !== "sin-picos" && spares < count) throw new Error("--recambio necesita al menos un pico de cada tipo por worker (0 solo con --prueba=sin-picos)");
const quotaFlag = (name: string): number | null => {
  const value = flag(name) === undefined ? null : Number(flag(name));
  if (process.argv.includes(`--${name}`)) throw new Error(`--${name}=N: falta la cantidad de piedra`);
  if (value !== null && (!Number.isInteger(value) || value < 1)) throw new Error(`--${name} debe ser un entero positivo`);
  return value;
};
const quota = quotaFlag("cuota");
const secondQuota = quotaFlag("cuota-cobble");
if (secondQuota !== null && picks !== 2) throw new Error("--cuota-cobble necesita --picos=2; con un pico, --cuota ya es la de cobblestone");
const stoneQuota = picks === 2 ? quota : null;
const cobbleQuota = picks === 2 ? secondQuota : quota;
const station = stoneQuota !== null || cobbleQuota !== null;
if (test === "rampa-fluidos") {
  if (rampMode !== "excavar" || count !== 1 || rehearsal) throw new Error("--prueba=rampa-fluidos es en el juego, con --rampa=excavar y --workers=1");
  if (height < RAMP_FLUIDS_MIN_HEIGHT) throw new Error(`--prueba=rampa-fluidos necesita --alto=${RAMP_FLUIDS_MIN_HEIGHT} o más`);
}
if (station && !chestsPerCategory) throw new Error("--cuota necesita --deposito=N");
if (station && test !== "ninguna" && test !== "cofres-llenos") throw new Error("--cuota solo es compatible con --prueba=ninguna y cofres-llenos");
// Unas nueve décimas del volumen acaban en piedra: si no cabe, los workers esperan al operador y la corrida se atasca.
// Con cuota solo tiene que caber ella; con dos picos, las dos.
const kept = picks === 2 ? (stoneQuota ?? Infinity) + (cobbleQuota ?? Infinity) : cobbleQuota ?? Infinity;
const stoneChests = Math.ceil(Math.min(kept, columns * rows * SECTOR * SECTOR * height * 0.9) / (54 * 64));
if (chestsPerCategory && chestsPerCategory < stoneChests) throw new Error(`--deposito=${chestsPerCategory} no basta para la piedra de esta área: hacen falta ${stoneChests}`);
if (test === "cofre-lleno" && chestsPerCategory < 2) throw new Error("--prueba=cofre-lleno necesita --deposito=2 o más");
if (test === "correccion" && (chestsPerCategory < 2 || count !== 1 || columns * rows < 2)) throw new Error("--prueba=correccion necesita --deposito=2 o más, --workers=1 y dos sectores o más");
if (test === "cofres-llenos" && !chestsPerCategory) throw new Error("--prueba=cofres-llenos necesita --deposito=N");
const watching = process.argv.includes("--mirar");
if (watching && rehearsal) throw new Error("--mirar es solo para el juego");
const sheltering = process.argv.includes("--seguro");
if (sheltering && !chestsPerCategory) throw new Error("--seguro necesita --deposito=N");
if (sheltering && rampMode) throw new Error("--seguro solo está resuelto sin --rampa");
if (test === "amenaza" || test === "inofensivo" || test === "muerte") {
  const needed = test === "muerte" ? 2 : 1;
  if (!sheltering || count !== needed || columns * rows < 2) throw new Error(`--prueba=${test} necesita --seguro, --workers=${needed} y dos sectores o más`);
}
if (test === "reinicio" && (!startup || count !== 1 || columns * rows * layers < 2)) {
  throw new Error("--prueba=reinicio necesita --arranque, --workers=1 y dos sectores o más");
}
const supplyFlag = (name: string, least: number, most: number): number | null => {
  if (process.argv.includes(`--${name}`)) throw new Error(`--${name}=N: falta la cantidad`);
  if (flag(name) === undefined) return null;
  const value = Number(flag(name));
  if (!Number.isInteger(value) || value < least || value > most) throw new Error(`--${name} debe estar entre ${least} y ${most}`);
  if (!chestsPerCategory || test !== "ninguna") throw new Error(`--${name} necesita --deposito=N y no admite --prueba`);
  return value;
};
const potions = supplyFlag("pociones", 0, 20);
const bread = supplyFlag("comida", 1, 640);
/** Pan que lleva cada worker con mochilas al empezar. */
const START_BREAD = 32;
const supplied = potions !== null || bread !== null;
// Se juzgan enteras con los ticks del cliente; en el relevo, además, el segundo no esperaría a que se le llame.
if (startup && (supplied || sheltering || test === "relevo")) throw new Error("--arranque no admite --pociones, --comida, --seguro ni --prueba=relevo");
// Sin prisa se tarda bastante más.
const seconds = Number(flag("segundos") ?? 300 + Math.ceil((potions === 0 ? 300 : 150) * columns * rows * layers / count) + (rampMode ? 15 * height : 0) + 60 * packs + (test === "reinicio" ? 420 : 0));
const terrain = orchestratedTerrain(columns, rows, height);
const walls = test === "paredes" || process.argv.includes("--paredes");
if (walls && rehearsal) throw new Error("--paredes es solo para el juego");
if (test === "paredes" && (count !== 1 || columns * rows !== 1 || height !== LAYER)) {
  throw new Error(`--prueba=paredes es con --workers=1 --sectores=1x1 y --alto=${LAYER}`);
}
const site = test === "paredes" ? wallsSite(terrain.box) : null;
const variant = parseVariant(flag("variante") ?? "cartridge-orey");
if (!variant.probe) throw new Error(`bench:orq necesita bench-probe, que ${variant.id} no admite`);
const serverDir = variantDir(variant);
const PROFILE = PROFILES["245"];
/** Sin que avance nada en este tiempo, la corrida se da por atascada. */
// Vaciar las mochilas no rompe nada: con todos en el depósito no avanza durante un rato.
const STALL_SECONDS = 120 + 15 * packs;
/** Cada cuánto se vacían los inventarios por RCON: dos sectores no caben en uno. */
const DRAIN_SECONDS = 5;
/** Con `cofres-llenos`, cuánto espera un worker antes de que se le vacíe un cofre. */
const EMPTY_AFTER_SECONDS = 20;
/** En el ensayo, lo que tarda el simulador en un sector y lo que tarda en "reabrirse el juego". */
const SIM_SECTOR_SECONDS = 6;
const SIM_REOPEN_SECONDS = 16;

const stamp = new Date().toISOString().slice(0, 19).replace(/[T:]/g, "-");
const session = join(BENCH_DIR, "runs", `${stamp}-orq${rehearsal ? "-ensayo" : ""}${startup ? "-arranque" : ""}-x${count}-${columns}x${rows}${height !== LAYER ? `-h${height}` : ""}${chestsPerCategory ? `-d${chestsPerCategory}` : ""}${rampMode ? `-rampa-${rampMode}${RAMP.side === "north" ? "" : `-${RAMP.side}`}` : ""}${test !== "ninguna" ? `-${test}` : ""}${walls && test !== "paredes" ? "-paredes" : ""}${picks === 2 ? "-2p" : ""}${quota !== null ? `-q${quota}` : ""}${secondQuota !== null ? `-c${secondQuota}` : ""}${compacting ? "-compactar" : ""}${sheltering ? "-seguro" : ""}${spares !== null ? `-recambio${spares}` : ""}${potions !== null ? `-pociones${potions}` : ""}${bread !== null ? `-comida${bread}` : ""}${packs ? `-mochilas${packs}` : ""}`);
const tokens = join(session, "tokens");
await mkdir(tokens, { recursive: true });
const removeTokens = () => {
  rmSync(tokens, { recursive: true, force: true });
  // Con `--arranque` cada carpeta de juego guarda una copia del suyo.
  if (startup) for (const w of workers) rmSync(join(w.gameDir, "config", "worker.json"), { force: true });
};
process.once("exit", removeTokens);

/** Ctrl+C cancela la corrida y deja que el cierre normal haga lo suyo; a la segunda, se sale ya. */
let cancel: (error: Error) => void;
const interrupted = new Promise<never>((_, reject) => { cancel = reject; });
interrupted.catch(() => undefined);
let signals = 0;
for (const signal of ["SIGINT", "SIGTERM", "SIGBREAK", "SIGHUP"] as const) {
  process.on(signal, () => {
    if (++signals > 1) process.exit(130);
    console.error("Cancelado: cerrando todo. Otra vez para salir sin esperar.");
    cancel(new Error("cancelado por el usuario"));
  });
}

interface Worker {
  readonly name: string;
  readonly token: string;
  readonly channel: ClientChannel;
  readonly gameDir: string;
  port: number;
  game: ManagedProcess | null;
  sim: ReturnType<typeof launchSim> | null;
  logs: string[];
}

const workers: Worker[] = Array.from({ length: count }, (_, i) => ({
  name: `W${i + 1}`, token: join(tokens, `W${i + 1}.token`), channel: new ClientChannel(), gameDir: join(CLIENT_DIR, `run-team-W${i + 1}`),
  port: 0, game: null, sim: null, logs: [],
}));

const baritone = await ensureArtifact(BARITONE);
const orchestratorDll = await buildOrchestrator();
const java = await findJava();
let template: string[] = [];
let classpath = "";
let packsJar: string | null = null;
const hashes: Record<string, string> = {};
if (rehearsal) {
  const build = await gradle(CLIENT_DIR, "simClasspath", `-PbaritoneJar=${baritone}`);
  if (await build.exit !== 0) throw new Error(`No compila bench-client:\n${build.output().slice(-4_000)}`);
  classpath = await readFile(join(CLIENT_DIR, "build", "sim-classpath.txt"), "utf8");
} else {
  await buildAll(baritone);
  await installPlugin(serverDir, true);
  if (packs) packsJar = await buildBackpacks();
  template = await clientCommand(baritone, join(session, "client-command.json"),
    "-PcontrolPort=0", `-PserverPort=${PORTS.client}`, "-PrunDir=run-team-template");
  for (const path of [join(serverDir, "plugins", "bench-probe.jar"), join(CLIENT_DIR, "build", "libs", "bench-client-0.1.0.jar"),
    ...packsJar ? [packsJar] : []]) {
    hashes[basename(path)] = createHash("sha256").update(await readFile(path)).digest("hex");
  }
}

let server: BenchServer | null = null;
let network: Awaited<ReturnType<typeof startNetwork>> | null = null;
let stack: Stack | null = null;
let memory: ReturnType<typeof watchMemory> | null = null;
/** Comando del servidor; en el ensayo no hay servidor y no se llama. */
const rcon = (command: string) => server!.rcon.command(command);
/** Siempre igual: tras un reinicio se conserva el mundo, el puerto y la configuración (la contraseña de RCON cambia). */
const launchServer = () => startServer(variant, { maxPlayers: MAX_WORKERS + 2, heap: "2G", backpacks: packsJar });

/** Con `--arranque` no hay canal que avise del cierre del juego. */
let gameLost: (error: Error) => void = () => undefined;

/** Lo que haría el usuario a mano, sin restos de una sesión anterior. */
async function writeWorkerFile(w: Worker): Promise<void> {
  const config = join(w.gameDir, "config");
  await mkdir(config, { recursive: true });
  for (const name of ["worker-state.json", "worker-state.json.dead"]) rmSync(join(config, name), { force: true });
  await writeFile(join(config, "worker.json"),
    JSON.stringify({ orchestrator: stack!.address, token: await readFile(w.token, "utf8"), grabar: recording, rutas: routes }));
}

/** El juego está dentro cuando su worker se conecta al orquestador. */
async function joined(w: Worker, game: ManagedProcess, log: string): Promise<void> {
  let closed = false;
  void game.exited.then(() => {
    closed = true;
    if (w.game === game) gameLost(new Error(`el juego de ${w.name} se cerró; ver ${log}`));
  });
  for (const deadline = performance.now() + 600_000; ; await sleep(1_000)) {
    const listed = await stack!.api<{ name: string; connected: boolean }[]>("GET", "/workers");
    if (listed.some((l) => l.name === w.name && l.connected)) return;
    if (closed || performance.now() > deadline) throw new Error(`${w.name} no llegó a conectarse; ver ${log}`);
  }
}

async function startGame(w: Worker): Promise<void> {
  const ready = startup ? null : w.channel.expect("ready", 600_000);
  const command = gameCommand(template, w.port, w.gameDir, w.name);
  const [program, ...rest] = startup ? command.filter((arg) => !arg.startsWith("-Dbench.control=")) : command;
  // Con `--arranque` va en `worker.json`, como lo pondría el usuario.
  const args = startup || routes === "baritone" ? rest : [`-Dbench.rutas=${routes}`, ...rest];
  const log = join(w.gameDir, w.logs.length ? `console-${w.logs.length + 1}.log` : "console.log");
  w.logs.push(log);
  const game = launch(program!, args, w.gameDir, log);
  w.game = game;
  if (!ready) return joined(w, game, log);
  void game.exited.then(() => { if (w.game === game) w.channel.fail(`el juego de ${w.name} se cerró; ver ${log}`); });
  await ready;
}

/** Con `--mirar`, un juego más, en modo espectador, para ver a los workers. No participa ni invalida la corrida. */
const WATCHER = "Mirador";
let watcher: ManagedProcess | null = null;

async function startWatcher(): Promise<void> {
  const gameDir = join(CLIENT_DIR, "run-mirador");
  await configureClient(gameDir, WATCHER_OPTIONS);
  // Con un `worker.json` se pondría a trabajar.
  rmSync(join(gameDir, "config", "worker.json"), { force: true });
  const [program, ...args] = watcherCommand(template, PORTS.server, gameDir, WATCHER);
  watcher = launch(program!, args, gameDir, join(gameDir, "console.log"));
  let closed = false;
  void watcher.exited.then(() => { closed = true; });
  for (const deadline = performance.now() + 300_000; ; await sleep(500)) {
    // `gamemode` no contesta nada si ya era espectador: se pregunta por el jugador y el modo se pone después.
    if (/has the following entity data/.test(await rcon(`data get entity ${WATCHER} Pos`))) {
      await rcon(`gamemode spectator ${WATCHER}`);
      break;
    }
    if (closed || performance.now() > deadline) throw new Error(`el espectador no llegó a entrar; ver ${join(gameDir, "console.log")}`);
  }
  console.log("Espectador listo");
}

interface View {
  readonly status: string;
  readonly layers: readonly { readonly number: number; readonly sectors: readonly { readonly ix: number; readonly iz: number; readonly status: string; readonly reworkCount: number; readonly blocksCleared: number }[] }[];
}

const sectorRows = (view: View): SectorRow[] => view.layers.flatMap((l) => l.sectors.map((s) => ({ layer: l.number, ...s })));

const assignmentsSql = (project: number) => `
SELECT coalesce(json_agg(json_build_object('id', a.id, 'worker', w.name, 'layer', l.number, 'ix', s.ix, 'iz', s.iz,
  'generation', a.generation, 'kind', a.kind, 'from', extract(epoch from a.created_at) * 1000,
  'to', extract(epoch from a.ended_at) * 1000, 'end', a.end_reason) ORDER BY a.id), '[]')
FROM assignments a JOIN sectors s ON s.id = a.sector_id JOIN layers l ON l.id = s.layer_id JOIN workers w ON w.id = a.worker_id
WHERE l.project_id = ${Number(project)}`;

/** Los ticks escritos; un juego matado puede dejar la última línea a medias. */
async function readTicks(path: string): Promise<ClientTick[]> {
  const lines = (await readFile(path, "utf8").catch(() => "")).split("\n");
  lines.pop();
  return lines.map((l) => JSON.parse(l) as ClientTick);
}

/** No hay comando que fije el hambre: se gasta con el efecto hasta el nivel pedido. */
async function starve(player: string): Promise<void> {
  await rcon(`effect give ${player} minecraft:hunger 600 127 true`);
  for (const deadline = performance.now() + 60_000; ;) {
    const reply = await rcon(`data get entity ${player} foodLevel`);
    const level = Number(/data: (\d+)/.exec(reply)?.[1] ?? Number.NaN);
    if (Number.isNaN(level)) throw new Error(`No se pudo leer el hambre: ${reply}`);
    if (level <= START_FOOD) break;
    if (performance.now() > deadline) throw new Error(`el hambre de ${player} sigue en ${level}`);
    await sleep(50);
  }
  await rcon(`effect clear ${player} minecraft:hunger`);
}

async function runOnce(name: string): Promise<boolean> {
  const dir = join(session, name);
  await mkdir(dir, { recursive: true });
  const { box } = terrain;
  const top = box.max.y + 1;
  const orchestrator = stack!;
  const area = { box: { min: box.min, max: box.max }, sectorSize: SECTOR, layerHeight: LAYER };
  // El trazado lo decide el orquestador: se le pide con un proyecto que no llega a empezar.
  let steps: readonly Vec3[] = [];
  if (rampMode) {
    const probe = await orchestrator.api<{ id: number }>("POST", "/projects", { name: `${name}-trazado`, ...area, ramp: RAMP });
    steps = (await orchestrator.api<{ config: { ramp: Vec3[] } }>("GET", `/projects/${probe.id}`)).config.ramp;
  }
  const consumables = [...potions !== null ? ["potions" as const] : [], ...bread !== null ? ["food" as const] : []];
  const depot = !chestsPerCategory ? null
    : rampMode ? rampNiche(box, steps, chestsPerCategory, station, compacting, spares !== null, consumables)
    : nicheSite(box, chestsPerCategory, station, compacting, spares !== null, consumables);
  const safe = sheltering ? safeRoom(box, count) : null;
  // El cuarto se talla y se prepara con el nicho; sus huecos tampoco son pared.
  const niche = depot && safe ? { ...depot, carve: [...depot.carve, ...safe.carve], setup: [...depot.setup, ...safe.setup] } : depot;
  /** Lo que no es pared: la puerta o el nicho del depósito y la rampa. */
  const openings = [...niche?.carve ?? [], ...rampBoxes(steps)];
  const fluids = test === "rampa-fluidos" ? rampFluids(box, steps, niche?.carve) : null;

  if (!rehearsal) {
    for (const w of workers) {
      for (const command of [`tp ${w.name} ${box.min.x + 8} ${TOP_Y + 1} -40 0 0`, `effect clear ${w.name}`, `clear ${w.name}`]) await rcon(command);
    }
    await sleep(500);
    await prepareTerrain(server!.rcon, terrain);
    await rcon("gamerule block_drops true");
    // Una rampa que ya existe: se talla antes de empezar, con los mismos puntos.
    if (rampMode === "existe") {
      for (const cell of rampCells(steps)) await fill(server!.rcon, { min: cell, max: cell }, "minecraft:air");
    }
    if (niche) {
      // Antes de `bench start`: lo que se quita para el nicho no es parte de la corrida.
      for (const part of niche.carve) await fill(server!.rcon, part, "minecraft:air");
      for (const command of niche.setup) {
        const reply = await rcon(command);
        if (!reply.startsWith("Changed the block")) throw new Error(`${command}: ${reply}`);
      }
      if (safe && !/^Test passed/i.test(await rcon(`execute if block ${safe.door.x} ${safe.door.y} ${safe.door.z} minecraft:oak_door`))) throw new Error("No quedó puesta la puerta del cuarto seguro");
      const stone = niche.chests.filter((c) => c.category === "stone");
      const filled = test === "cofre-lleno" ? fillerCommands(stone[0]!, 2) : test === "cofres-llenos" ? stone.flatMap((c) => fillerCommands(c)) : [];
      for (const command of filled) {
        const reply = await rcon(command);
        if (!reply.startsWith("Replaced")) throw new Error(`No se pudo llenar el cofre: ${reply}`);
      }
      if (spares !== null) {
        for (const command of toolChestCommands(niche.tools!, spares)) {
          const reply = await rcon(command);
          if (!reply.startsWith("Replaced")) throw new Error(`No se pudo poner un pico en el cofre: ${reply}`);
        }
      }
      for (const command of [...potions !== null ? potionChestCommands(niche.potions!, potions) : [],
        ...bread !== null ? foodChestCommands(niche.food!, bread) : []]) {
        const reply = await rcon(command);
        if (!reply.startsWith("Replaced")) throw new Error(`No se pudo llenar el cofre de consumibles: ${reply}`);
      }
    }
    if (test === "muerte") {
      // Reaparece dentro del nicho, desde donde llega a pie al cuarto; los picos no se sueltan.
      for (const [command, expected] of [["gamerule keep_inventory true", "true"],
        [`spawnpoint ${workers[0]!.name} ${box.min.x + 1} ${box.min.y} ${box.min.z - 3}`, "Set"]] as const) {
        const reply = await rcon(command);
        if (!reply.includes(expected)) throw new Error(`${command}: ${reply}`);
      }
    }
    // En pacífico el hambre no baja.
    if (bread !== null) await rcon("difficulty easy");
    for (const [i, w] of workers.entries()) {
      // Repartidos por las esquinas de la caja, arriba: desde ahí se puede empezar cualquier sector.
      const x = i % 2 === 0 ? box.min.x + 2.5 : box.max.x - 1.5;
      const z = i % 4 < 2 ? box.min.z + 1.5 : box.max.z - 0.5;
      for (const command of [
        `gamemode survival ${w.name}`, `tp ${w.name} ${x} ${top} ${z} 0 0`,
        ...(spares !== null ? PICK_TYPES.map((type) => pickItem(type, startDamage(spares > 0)[type]))
          : picks === 2 ? [SILK_PICKAXE, FORTUNE_PICKAXE] : [PICKAXE]).map((pick, slot) => `item replace entity ${w.name} hotbar.${slot} with ${pick}`),
        ...bread === null ? [`effect give ${w.name} minecraft:saturation infinite 0 true`] : [],
        ...potions === null ? [`effect give ${w.name} minecraft:haste ${seconds + 600} 1`] : [],
        ...potions ? [`item replace entity ${w.name} hotbar.2 with ${HASTE_POTION}`] : [],
        // Sin pan al empezar, el primer viaje es obligatorio y las mochilas no pueden ahorrarlo.
        ...bread !== null && packs ? [`item replace entity ${w.name} hotbar.8 with minecraft:bread ${START_BREAD}`] : [],
      ]) await rcon(command);
      for (const command of backpackCommands(w.name, packs)) {
        const reply = await rcon(command);
        if (!reply.startsWith("Replaced")) throw new Error(`No se pudo dar una mochila: ${reply}`);
      }
      if (bread !== null) await starve(w.name);
    }
    for (const command of [...site?.setup ?? [], ...fluids?.setup ?? []]) {
      const reply = await rcon(command);
      if (!reply.startsWith("Changed the block")) throw new Error(`${command}: ${reply}`);
    }
    if (watching) {
      const [x, z] = [(box.min.x + box.max.x + 1) / 2, (box.min.z + box.max.z + 1) / 2];
      await rcon(`tp ${WATCHER} ${x} ${top + 24} ${box.min.z - 8} facing ${x} ${box.min.y} ${z}`);
    }
    await rcon("bench stop");
  }
  const zones = recording ? zoneCommands(box, niche?.carve ?? [], safe?.room ?? null) : [];
  /** Las zonas se copian por porciones antes de empezar, para no crear un pico dentro de la corrida. */
  const startProbe = async (run: string) => {
    rmSync(join(serverDir, "plugins", "BenchProbe", `${run}.grabacion.jsonl`), { force: true });
    for (const command of zones) {
      const reply = await rcon(command);
      if (!reply.startsWith("ok")) throw new Error(`${command}: ${reply}`);
    }
    if (zones.length) {
      for (const deadline = performance.now() + 120_000; ; await sleep(250)) {
        const reply = await rcon("bench prepara");
        if (reply.startsWith("ok")) break;
        if (!reply.startsWith("preparando") || performance.now() > deadline) throw new Error(`bench prepara: ${reply}`);
      }
    }
    const started = await rcon(`bench start ${run}`);
    if (!started.startsWith("ok")) throw new Error(`bench start: ${started}`);
    console.log(`Inicio: ${started}`);
  };
  if (!rehearsal) {
    // Con `--arranque` el mod graba en su carpeta de juego: que no quede nada de antes.
    if (startup) for (const w of workers) rmSync(join(w.gameDir, "config", "grabaciones"), { recursive: true, force: true });
    await startProbe(name);
  }

  const { id: project } = await orchestrator.api<{ id: number }>("POST", "/projects", {
    name, ...area, activeWorkers: count,
    // Con `existe` el proyecto no la pide: no hay nada que excavar.
    ramp: rampMode === "excavar" ? RAMP : undefined,
    storage: niche && [
      ...niche.chests.map((c) => ({ category: c.category, chest: c.halves[0], stand: c.stand })),
      ...niche.lava ? [{ category: "lava", chest: niche.lava.chest, stand: niche.lava.stand }] : [],
      ...niche.table ? [{ category: "crafting", chest: niche.table.chest, stand: niche.table.stand }] : [],
      ...niche.tools ? [{ category: "tools", chest: niche.tools.chest, stand: niche.tools.stand }] : [],
      ...niche.potions ? [{ category: "potions", chest: niche.potions.chest, stand: niche.potions.stand }] : [],
      ...niche.food ? [{ category: "food", chest: niche.food.chest, stand: niche.food.stand }] : [],
      // Del sitio seguro solo cuenta `stand`.
      ...(safe?.stands ?? []).map((stand) => ({ category: "safe", chest: stand, stand })),
    ] || undefined,
    stoneQuota: stoneQuota ?? undefined,
    cobbleQuota: cobbleQuota ?? undefined,
    // La API parcha por defecto: sin `--paredes` hay que decir que no.
    repairWalls: walls,
    // La puerta, el nicho y la rampa no son pared: si no, el worker los tapiaría.
    openings: openings.length > 0 ? openings : undefined,
  });

  if (safe) {
    const { config } = await orchestrator.api<{ config: { storage: { category: string }[] } }>("GET", `/projects/${project}`);
    const declared = config.storage.filter((s) => s.category === "safe").length;
    if (declared !== safe.stands.length) throw new Error(`El orquestador tiene ${declared} sitios seguros y se declararon ${safe.stands.length}`);
  }

  /** Fallos de los clientes: su aviso de error o su cierre. */
  let clientFail: (error: Error) => void;
  const clientFailed = new Promise<never>((_, reject) => { clientFail = reject; });
  clientFailed.catch(() => undefined);
  gameLost = (error) => clientFail(error);
  const tickFiles = workers.map((w) => [join(dir, `client-ticks-${w.name}.jsonl`)]);
  const openSim = (w: Worker) => {
    w.sim = launchSim(java, classpath, [orchestrator.address, w.token, join(dir, `pendientes-${w.name}.json`), join(dir, "terreno"), String(SIM_SECTOR_SECONDS)],
      () => clientFail(new Error(`${w.name}: el simulador se cerró`)));
  };
  const order = (w: Worker, i: number) => w.channel.send({
    type: "run", id: name, controller: "orquestado", server: orchestrator.address, tokenFile: w.token,
    state: join(dir, `pendientes-${w.name}.json`), haste: potions === null, seconds: seconds + 300, output: tickFiles[i]!.at(-1)!, resume: true,
    grabar: recording,
  });
  /** Pone a un worker a obedecer al orquestador. */
  const enlist = (w: Worker, i: number) => {
    if (rehearsal) openSim(w);
    else if (!startup) order(w, i);
  };
  /** En el relevo, el segundo espera en el mundo hasta que se le llame. */
  const first = test === "relevo" ? workers.slice(0, 1) : workers;
  if (!rehearsal && !startup) {
    for (const w of workers) {
      // El cliente no envía `done` hasta agotar su tiempo: esta espera solo sirve para enterarse si falla.
      w.channel.expect("done", (seconds + 600) * 1_000, name)
        .then(() => clientFail(new Error(`${w.name}: el cliente dio la corrida por terminada`)), (error: Error) => clientFail(new Error(`${w.name}: ${error.message}`)));
    }
  }
  for (const [i, w] of first.entries()) enlist(w, i);

  let failure: Error | null = null;
  let done = false;
  let interruptedDone = false;
  let cutWorker: string | null = null;
  const removed = workers.map((): Record<string, number> => ({}));
  let waited: { worker: string; seconds: number } | null = null;
  let pickWait: PicksData["waited"] = null;
  let threat: SafetyData["threat"] = null;
  let death: SafetyData["death"] = null;
  let doorClosed: SafetyData["doorClosed"] = null;
  const position = async (w: Worker): Promise<[number, number, number]> => {
    const reply = await rcon(`data get entity ${w.name} Pos`);
    const found = /\[(-?[\d.]+)d, (-?[\d.]+)d, (-?[\d.]+)d\]/.exec(reply);
    if (!found) throw new Error(`No se pudo leer la posición: ${reply}`);
    return [Number(found[1]), Number(found[2]), Number(found[3])];
  };
  /** Pone el modelo de un mob a la vista del worker y lo quita pasado un rato. */
  const expose = async (w: Worker, model: string) => {
    const command = summonThreat(await position(w), model);
    const from = Date.now();
    const reply = await rcon(command);
    if (!reply.startsWith("Summoned")) throw new Error(`${command}: ${reply}`);
    await sleep(THREAT_SECONDS * 1_000);
    const removed = await rcon(removeThreat);
    if (!removed.startsWith("Killed")) throw new Error(`${removeThreat}: ${removed}`);
    threat = { from, to: Date.now() };
    if (test === "amenaza") doorClosed = await shut(w, 25_000);
  };
  /** Con el worker ya dentro, la puerta tiene que quedar cerrada. */
  const shut = async (w: Worker, limit: number) => {
    const { x, y, z } = safe!.door;
    for (const deadline = Date.now() + limit; !done && Date.now() < deadline; await sleep(500)) {
      if (inRoom(safe!.room, await position(w)) && /^Test passed/i.test(await rcon(`execute if block ${x} ${y} ${z} minecraft:oak_door[open=false]`))) return true;
    }
    return false;
  };
  const slay = async (w: Worker) => {
    cutWorker = w.name;
    const reply = await rcon(`kill ${w.name}`);
    if (!reply.startsWith("Killed")) throw new Error(`kill ${w.name}: ${reply}`);
  };
  /** Lo que se hace en la página con el proyecto en pausa: primero mal el servidor y después bien. */
  const correct = async (w: Worker) => {
    const path = `/projects/${project}`;
    const elsewhere = "127.0.0.1:1";
    const broken = async () => (JSON.parse(await rcon("bench status")) as { players: Record<string, { breaks: number }> }).players[w.name]!.breaks;
    const { config } = await orchestrator.api<{ config: { storage: { category: string }[] } }>("GET", path);
    const gone = config.storage.findIndex((s) => s.category === "stone");
    await orchestrator.api("POST", `${path}/pause`);
    await sleep(5_000);
    await orchestrator.api("POST", "/servers", { address: elsewhere });
    await orchestrator.api("PUT", `${path}/config`, { storage: config.storage.filter((_, i) => i !== gone), server: elsewhere });
    await orchestrator.api("POST", `${path}/resume`);
    await sleep(3_000);
    const before = await broken();
    await sleep(15_000);
    const during = await broken() - before;
    if (during > 0) throw new Error(`${during} roturas con otro servidor de destino`);
    const notices = Number(await orchestrator.query(`SELECT count(*) FROM events WHERE kind = 'wrong_server' AND project_id = ${Number(project)}`));
    if (notices !== 1) throw new Error(`${notices} avisos wrong_server en vez de 1`);
    await orchestrator.api("POST", `${path}/pause`);
    await orchestrator.api("PUT", `${path}/config`, { server: "127.0.0.1" });
    await orchestrator.api("POST", `${path}/resume`);
  };
  /** Con el piso ya cerrado: el muerto tiene que estar en el cuarto y volver a estar disponible al reactivarlo. */
  const revive = async (w: Worker) => {
    const poll = async (ready: () => Promise<boolean>, limit: number) => {
      for (const deadline = performance.now() + limit; !done;) {
        if (await ready()) return true;
        if (performance.now() > deadline) break;
        await sleep(500);
      }
      return false;
    };
    const sheltered = await poll(async () => inRoom(safe!.room, await position(w)), 60_000);
    doorClosed = await shut(w, 10_000);
    // `w.name` es W1, puesto por el propio banco.
    const id = Number(await orchestrator.query(`SELECT id FROM workers WHERE name = '${w.name}'`));
    await orchestrator.api("POST", `/workers/${id}/reactivate`);
    const reactivated = await poll(async () => Number(await orchestrator.query(
      `SELECT count(*) FROM workers WHERE id = ${id} AND dead_at IS NULL AND state <> 'DEAD'`)) === 1, 30_000);
    const events = Number(await orchestrator.query(`SELECT count(*) FROM events WHERE kind = 'worker_dead' AND worker_id = ${id} AND project_id = ${Number(project)}`));
    death = { worker: w.name, sheltered, reactivated, events };
  };
  const probeFile = (file: string) => join(serverDir, "plugins", "BenchProbe", file);
  const readEvents = async (file: string): Promise<ServerEvent[]> =>
    (await readFile(probeFile(`${file}.jsonl`), "utf8")).split("\n").filter(Boolean).map((l) => JSON.parse(l) as ServerEvent);
  /** La primera parte de la corrida, ya cerrada por el reinicio. */
  let restart: { readonly stopped: number; readonly summary: PluginSummary; readonly events: ServerEvent[]; readonly restored: string[] } | null = null;
  /** Apaga el servidor y lo vuelve a arrancar. No se le dice nada al cliente: tiene que volver solo. */
  const restartServer = async (w: Worker) => {
    const connected = async () => (await orchestrator.api<{ name: string; connected: boolean }[]>("GET", "/workers"))
      .some((l) => l.name === w.name && l.connected);
    const until = async (what: string, ready: () => Promise<boolean>, limit: number) => {
      for (const deadline = performance.now() + limit * 1_000; !done; await sleep(500)) {
        if (await ready()) return;
        if (performance.now() > deadline) throw new Error(`reinicio: ${w.name} no ${what} en ${limit} s`);
      }
    };
    cutWorker = w.name;
    rmSync(probeFile(`${name}.summary.json`), { force: true });
    const stopped = Date.now();
    await server!.stop();
    server = null;
    // El resumen y los eventos los deja el plugin al apagarse.
    const summary = JSON.parse(await readFile(probeFile(`${name}.summary.json`), "utf8")) as PluginSummary;
    // Dónde estaban el jugador y los objetos vale solo al final.
    const events = (await readEvents(name)).filter((e) => e.type !== "ground" && e.type !== "player");
    await until("perdió el servidor", async () => !await connected(), 30);
    // Si la corrida ya se dio por fallida, no se abre otro servidor que nadie cerraría.
    if (done) return;
    server = await launchServer();
    await startProbe(`${name}-2`);
    // Esperas de 30, 60 y 120 s, por si el servidor tarda en volver.
    await until("volvió a entrar solo", connected, 420);
    const restored: string[] = [];
    const effects = await rcon(`data get entity ${w.name} active_effects`);
    for (const [wanted, effect, command] of [[potions === null, "haste", `haste ${seconds + 600} 1`], [bread === null, "saturation", "saturation infinite 0 true"]] as const) {
      if (!wanted || effects.includes(`minecraft:${effect}`)) continue;
      await rcon(`effect give ${w.name} minecraft:${command}`);
      restored.push(effect);
    }
    if (spares === null && await countItems(server.rcon, "minecraft:netherite_pickaxe", w.name) < picks) {
      for (const [slot, pick] of (picks === 2 ? [SILK_PICKAXE, FORTUNE_PICKAXE] : [PICKAXE]).entries()) {
        await rcon(`item replace entity ${w.name} hotbar.${slot} with ${pick}`);
      }
      restored.push("pico");
    }
    restart = { stopped, summary, events, restored };
    await until("volvió a romper", async () =>
      ((JSON.parse(await rcon("bench status")) as { players: Record<string, { breaks: number }> }).players[w.name]?.breaks ?? 0) > 0, 120);
  };
  const inState = async (states: string) => (await orchestrator.query(`SELECT coalesce(string_agg(name, ','), '') FROM workers WHERE state IN (${states})`))
    .trim().split(",").filter(Boolean);
  const waitingSince = new Map<string, number>();
  /** Vacía el primer cofre de piedra cuando alguien lleva el tiempo pedido esperando. */
  const relieve = async () => {
    const waiting = await inState("'WAITING_FOR_OPERATOR'");
    for (const name of [...waitingSince.keys()]) if (!waiting.includes(name)) waitingSince.delete(name);
    for (const name of waiting) {
      const since = waitingSince.get(name) ?? performance.now();
      waitingSince.set(name, since);
      const elapsed = Math.round((performance.now() - since) / 1e3);
      if (waited || elapsed < EMPTY_AFTER_SECONDS) continue;
      waited = { worker: name, seconds: elapsed };
      console.log(`  ${name} lleva ${elapsed} s esperando: se vacía un cofre`);
      for (const command of emptyCommands(niche!.chests[0]!)) await rcon(command);
    }
  };
  /** Repone picos cuando alguien lleva el tiempo pedido esperando sin ninguno. */
  const restock = async () => {
    const waiting = await inState("'WAITING_FOR_OPERATOR'");
    for (const name of [...waitingSince.keys()]) if (!waiting.includes(name)) waitingSince.delete(name);
    for (const name of waiting) {
      const since = waitingSince.get(name) ?? Date.now();
      waitingSince.set(name, since);
      if (pickWait || Date.now() - since < EMPTY_AFTER_SECONDS * 1_000) continue;
      pickWait = { worker: name, from: since, to: Date.now() };
      console.log(`  ${name} lleva ${Math.round((pickWait.to - since) / 1e3)} s sin picos: se reponen`);
      for (const command of restockCommands(niche!.tools!)) await rcon(command);
    }
  };
  const chestItems = async (chest: NicheChest, types: Iterable<string>): Promise<ItemCounts> => {
    const items: Record<string, number> = {};
    for (const type of types) {
      for (const command of countCommands(chest, type)) {
        const found = parseTest(await rcon(command)) ?? 0;
        if (found) items[type] = (items[type] ?? 0) + found;
      }
    }
    return items;
  };
  /** Con el juego cerrado a propósito no hay a quién vaciar; el servidor guarda su inventario para después. */
  const away = (w: Worker) => cutWorker === w.name && !interruptedDone;
  const drained = picks === 2 ? [...DRAINED, "minecraft:stone"] : DRAINED;
  const drain = async () => {
    // Con depósito, quien vacía los inventarios es el propio worker.
    if (niche) return;
    for (const [i, w] of workers.entries()) {
      // La reserva para parchar es una sola, entre los dos tipos de piedra.
      let reserve = 64;
      for (const type of drained) {
        // Con paredes o rampa por excavar se le deja un montón de piedra para parchar o apoyar.
        let max = "";
        if ((walls || rampMode === "excavar") && (STONES as readonly string[]).includes(type)) {
          const held = await countItems(server!.rcon, type, w.name).catch((error: Error) => {
            if (away(w)) return null;
            throw error;
          });
          if (held === null) break;
          const spare = held - reserve;
          reserve = Math.max(0, reserve - held);
          if (spare <= 0) continue;
          max = ` ${spare}`;
        }
        const reply = await rcon(`clear ${w.name} ${type}${max}`);
        if (away(w) && /^No player was found/i.test(reply)) break;
        removed[i]![type] = (removed[i]![type] ?? 0) + parseClear(reply);
      }
    }
  };

  const killClient = async (w: Worker) => {
    cutWorker = w.name;
    if (rehearsal) {
      await w.sim!.kill();
      await appendFile(join(dir, `client-${w.name}.log`), w.sim!.output());
      w.sim = null;
      return;
    }
    const game = w.game!;
    w.game = null;
    w.channel.detach();
    game.child.kill();
    await game.exited;
  };
  /** Lo vuelve a abrir con los mismos pendientes. */
  const reopen = async (w: Worker, i: number) => {
    if (rehearsal) {
      openSim(w);
      return;
    }
    tickFiles[i]!.push(join(dir, `client-ticks-${w.name}-2.jsonl`));
    await startGame(w);
    if (!startup) order(w, i);
  };
  /** Mata el juego a mitad de su sector y lo vuelve a abrir. */
  const cut = async (w: Worker, i: number) => {
    await killClient(w);
    // El juego real tarda en abrirse más que el plazo del sector; el simulador no.
    if (rehearsal) await sleep(SIM_REOPEN_SECONDS * 1_000);
    await reopen(w, i);
  };

  /** Corta a W1, espera a que su sector quede libre, llama a W2 y solo cuando lo tiene reabre a W1. */
  const takeOver = async () => {
    const sectorStates = async () => sectorRows(await orchestrator.api<View>("GET", `/projects/${project}`));
    const held = (await sectorStates()).find((s) => s.status === "mining");
    if (!held) throw new Error("relevo: no hay un sector a medias");
    const until = async (what: string, ready: (status: string) => boolean) => {
      for (const deadline = performance.now() + 60_000; !done;) {
        const now = (await sectorStates()).find((s) => s.layer === held.layer && s.ix === held.ix && s.iz === held.iz)!;
        if (ready(now.status)) return;
        if (performance.now() > deadline) throw new Error(`relevo: el sector no ${what} en 60 s`);
        await sleep(500);
      }
    };
    await killClient(workers[0]!);
    await until("quedó libre", (status) => status === "pending");
    enlist(workers[1]!, 1);
    await until("pasó al segundo worker", (status) => status !== "pending");
    if (!done) await reopen(workers[0]!, 0);
  };

  const heldPacks = async (detail: boolean): Promise<PackState[]> => {
    const held: PackState[] = [];
    for (const w of workers) held.push(...await readPacks(w.name, rcon, detail));
    return held;
  };
  /** El último sector puede haberse entregado mientras otro worker aún guardaba. */
  const settle = async () => {
    await sleep(2_000);
    for (const deadline = performance.now() + 60_000; !done && performance.now() < deadline;) {
      if ((await inState("'DEPOSITING', 'NAVIGATING', 'WAITING_FOR_OPERATOR'")).length === 0) break;
      await sleep(1_000);
    }
  };
  /** Sin sector que hacer, a los 10 s van a entregar lo que llevan en las mochilas. */
  const emptyPacks = async () => {
    for (const deadline = performance.now() + (120 + 40 * packs) * 1_000; !done && performance.now() < deadline; await sleep(2_000)) {
      if ((await heldPacks(false)).every((pack) => pack.empty)) return;
    }
  };

  const drive = async () => {
    // Con todos conectados antes de empezar, cada uno recibe su sector y nadie se queda arriba para repasar.
    for (const deadline = performance.now() + 60_000; ;) {
      if (done) return;
      const connected = await orchestrator.api<{ name: string; connected: boolean }[]>("GET", "/workers");
      if (first.every((w) => connected.some((c) => c.name === w.name && c.connected))) break;
      if (performance.now() > deadline) throw new Error("no se conectaron todos los workers en 60 s");
      await sleep(500);
    }
    await sleep(3_000);
    await orchestrator.api("POST", `/projects/${project}/start`);
    const start = performance.now();
    let last = "";
    let lastChange = start;
    let drained = start;
    let interruption: Promise<void> | null = null;
    let interruptionError: unknown = null;
    for (;;) {
      if (interruptionError) throw interruptionError;
      // Mientras el orquestador se reinicia, la API no responde.
      const view = await orchestrator.api<View>("GET", `/projects/${project}`).catch(() => null);
      const status = rehearsal ? null : JSON.parse(await rcon("bench status")) as { players: Record<string, { breaks: number; picked: number }>; msptP95: number };
      const elapsed = Math.round((performance.now() - start) / 1e3);
      if (view) {
        const sectors = sectorRows(view);
        if (view.status === "completed" && (interruption !== null) === interrupts(test)) break;
        if (view.status === "completed") throw new Error(`el proyecto terminó sin llegar a hacer la prueba "${test}"`);
        const signature = JSON.stringify([status?.players, view.layers.map((l) => l.sectors.map((s) => [s.status, s.blocksCleared]))]);
        if (signature !== last) {
          last = signature;
          lastChange = performance.now();
          const line = { segundos: elapsed, sectores: sectors.map((s) => s.status), ...status };
          await appendFile(join(dir, "progreso.jsonl"), JSON.stringify(line) + "\n");
        }
        // A mitad del segundo sector con un solo worker, para que haya entrado por un vecino; si no, del primero.
        const half = volume(box) / (columns * rows * layers) * (count === 1 && columns * rows * layers > 1 ? 1.5 : 0.5);
        // Con la rampa por excavar, el corte va a la mitad de sus roturas: es lo primero que se reparte.
        const cutAt = test === "corte" && rampMode === "excavar" ? Math.ceil(rampCells(steps).length / 2) : half;
        const due = rehearsal ? sectors.some((s) => s.status === "mining") && elapsed >= 2 : (status!.players[workers[0]!.name]?.breaks ?? 0) >= cutAt;
        if (interrupts(test) && !interruption && due) {
          console.log(`  ${test} a los ${elapsed} s`);
          if (test === "reinicio") {
            // Aquí y no en paralelo: con el servidor apagado este bucle no tiene a quién preguntar.
            interruption = restartServer(workers[0]!);
            await interruption;
            interruptedDone = true;
            lastChange = performance.now();
            continue;
          }
          interruption = (test === "corte" ? cut(workers[0]!, 0) : test === "relevo" ? takeOver()
            : test === "amenaza" || test === "inofensivo" ? expose(workers[0]!, THREAT_MODELS[test])
            : test === "muerte" ? slay(workers[0]!) : test === "correccion" ? correct(workers[0]!) : orchestrator.restart())
            .then(() => { interruptedDone = true; }, (error: unknown) => { interruptionError = error; });
        }
        if (elapsed % 20 === 0) console.log(`  ${elapsed} s | ${sectors.filter((s) => s.status === "verified").length}/${sectors.length} verificados, ${sectors.filter((s) => s.status === "mining" || s.status === "verifying").length} en curso | roturas ${Object.values(status?.players ?? {}).reduce((sum, p) => sum + p.breaks, 0)}`);
      }
      if (elapsed > seconds) throw new Error(`agotó el tope de ${seconds} s sin completar el proyecto`);
      if (performance.now() - lastChange > STALL_SECONDS * 1_000) throw new Error(`atascado: ${STALL_SECONDS} s sin que avance nada`);
      if (!rehearsal && performance.now() - drained >= DRAIN_SECONDS * 1_000) {
        drained = performance.now();
        await drain();
      }
      if (test === "cofres-llenos") await relieve();
      if (test === "sin-picos") await restock();
      await sleep(1_000);
      if (done) return;
    }
    if (niche) await settle();
    await interruption;
    if (interruptionError) throw interruptionError;
    if (test === "muerte") await revive(workers[0]!);
    if (packs) {
      await emptyPacks();
      await settle();
    }
    // Las últimas roturas y objetos siguen en camino; con consumibles, además, puede estar comiendo.
    await sleep(supplied ? 5_000 : 2_000);
  };

  try {
    await Promise.race([drive(), clientFailed, orchestrator.failed, interrupted]);
  } catch (error) {
    failure = error as Error;
  }
  done = true;

  const attempt = async (step: () => Promise<unknown>) => {
    try { await step(); } catch (error) {
      console.warn(`No se pudo guardar parte de la corrida: ${(error as Error).message}`);
      failure ??= error as Error;
    }
  };
  // `abort` detiene al worker, que guarda sus ticks, y deja el juego abierto para la repetición siguiente.
  for (const w of workers) {
    w.channel.send({ type: "abort" });
    if (w.sim) {
      await w.sim.kill();
      await attempt(() => appendFile(join(dir, `client-${w.name}.log`), w.sim!.output()));
      w.sim = null;
    }
  }
  await sleep(1_000);
  // Lo que el banco limpie a partir de aquí ya no es parte de la corrida.
  if (recording) await attempt(() => rcon("bench fin-grabacion"));

  let sectors: SectorRow[] = [];
  let assignments: AssignmentRow[] = [];
  let projectStatus = "desconocido";
  await attempt(async () => {
    const view = await orchestrator.api<View>("GET", `/projects/${project}`);
    projectStatus = view.status;
    sectors = sectorRows(view);
    assignments = JSON.parse(await orchestrator.query(assignmentsSql(project))) as AssignmentRow[];
    await writeFile(join(dir, "assignments.json"), JSON.stringify(assignments, null, 2));
    // El siguiente proyecto no puede empezar con este en marcha.
    if (view.status !== "completed") await orchestrator.api("POST", `/projects/${project}/stop`);
  });
  /** Sin grabación la corrida sigue valiendo: solo se avisa. */
  const collect = async (what: string, step: () => Promise<unknown>) => {
    try {
      if (await step() === false) console.warn(`Falta ${what}`);
    } catch (error) {
      console.warn(`No se pudo guardar ${what}: ${(error as Error).message}`);
    }
  };
  if (recording) await collect("reparto.jsonl", () => exportDispatch(orchestrator.query, project, join(dir, "reparto.jsonl.gz")));

  let plugin: PluginSummary | null = null;
  let events: ServerEvent[] = [];
  let left = 0;
  const collected: Record<string, number> = {};
  let storage: StorageData | null = null;
  let repaired: WallsData | null = null;
  let ramp: RampData | null = null;
  let pickData: PicksData | null = null;
  let supplyData: SuppliesData | null = null;
  let packData: PackState[] = [];
  const isBlock = async ({ x, y, z }: Vec3, block: string) => /^Test passed/i.test(await rcon(`execute if block ${x} ${y} ${z} ${block}`));
  if (!rehearsal) {
    await attempt(async () => {
      await drain();
      plugin = JSON.parse(await rcon("bench stop")) as PluginSummary;
      if (restart) plugin = joinSummaries(restart.summary, plugin);
      if (bread !== null) await rcon("difficulty peaceful");
      // El servidor conserva las reglas entre corridas.
      if (test === "muerte") await rcon("gamerule keep_inventory false");
      if (threat === null && (test === "amenaza" || test === "inofensivo")) await rcon(removeThreat);
      events = restart ? [...restart.events, ...await readEvents(`${name}-2`)] : await readEvents(name);
      await writeFile(join(dir, "server-events.jsonl"), events.map((e) => JSON.stringify(e)).join("\n") + "\n");
      left = await countSolid(server!.rcon, box);
      if (walls) {
        const open: string[] = [];
        const sealed: string[] = [];
        const oreAbove: string[] = [];
        const isOre = async (cell: Vec3): Promise<boolean> => {
          for (const ore of ORES) if (await isBlock(cell, ore)) return true;
          return false;
        };
        // El piso más bajo no tiene otro debajo desde el que se le abra una veta.
        const lowestTop = box.max.y - (layers - 1) * LAYER;
        for (const cell of wallCells(box, openings)) {
          if (await isBlock(cell, "minecraft:stone") || await isBlock(cell, "minecraft:cobblestone")) continue;
          (cell.y > lowestTop && await isOre(cell) ? oreAbove : open).push(`${cell.x} ${cell.y} ${cell.z}`);
        }
        // Y lo roto detrás de la superficie: un hueco encerrado no se ve desde dentro.
        for (const { type, cancelled, pos: [x, y, z] } of events) {
          if (type !== "break" || cancelled || inBox(box, { x, y, z }) || openings.some((opening) => inBox(opening, { x, y, z }))) continue;
          if (await isBlock({ x, y, z }, "minecraft:air")) sealed.push(`${x} ${y} ${z}`);
        }
        const unplugged: string[] = [];
        for (const cell of site?.plugged ?? []) {
          if (!await isBlock(cell, "minecraft:cobblestone") && !await isBlock(cell, "minecraft:stone")) {
            unplugged.push(`${cell.x} ${cell.y} ${cell.z}`);
          }
        }
        // Con Fortuna III un mineral suelta hasta 4: es lo que puede llevarse la lava.
        const byLava = picks === 2 ? site?.byLava.flatMap((item) => [item, item, item, item]) : site?.byLava;
        repaired = { open, sealed, oreAbove, unplugged, mustBreak: site?.mustBreak ?? [], byLava };
      }
      if (rampMode === "excavar") {
        const blocked: string[] = [];
        for (const cell of rampCells(steps)) if (!await isBlock(cell, "minecraft:air")) blocked.push(cellKey(cell));
        const unsupported: string[] = [];
        for (const cell of rampSupports(steps)) {
          for (const nothing of ["minecraft:air", "minecraft:water", "minecraft:lava"]) {
            if (await isBlock(cell, nothing)) unsupported.push(cellKey(cell));
          }
        }
        ramp = { steps, blocked, unsupported };
        if (fluids) {
          const isFluid = async (cell: Vec3) => await isBlock(cell, "minecraft:water") || await isBlock(cell, "minecraft:lava");
          const flooded: string[] = [];
          for (const cell of rampCells(steps)) if (await isFluid(cell)) flooded.push(cellKey(cell));
          const exposed: string[] = [];
          for (const source of fluids.sources) {
            if (await isBlock(source, "minecraft:cobblestone") || await isBlock(source, "minecraft:stone")) continue;
            // Aislada: sigue siendo fluido y no tiene a dónde ir.
            let isolated = await isFluid(source);
            for (const [dx, dy, dz] of [[1, 0, 0], [-1, 0, 0], [0, 1, 0], [0, -1, 0], [0, 0, 1], [0, 0, -1]] as const) {
              const side = { x: source.x + dx, y: source.y + dy, z: source.z + dz };
              if (isolated && (await isBlock(side, "minecraft:air") || await isFluid(side))) isolated = false;
            }
            if (!isolated) exposed.push(cellKey(source));
          }
          ramp = { ...ramp, flooded, exposed, lava: fluids.lava };
        }
      }
      if (spares !== null) {
        const held: PickItem[] = [];
        const chest: PickItem[] = [];
        for (const w of workers) {
          for (let slot = 0; slot < 36; slot++) {
            const pick = await readPick(playerSlotQuery(w.name, slot), rcon);
            if (pick) held.push(pick);
          }
        }
        for (let slot = 0; slot < 27; slot++) {
          const pick = await readPick(chestSlotQuery(niche!.tools!, slot), rcon);
          if (pick) chest.push(pick);
        }
        const each = count + spares + traps(spares) + (pickWait ? 1 : 0);
        pickData = { traps: traps(spares), given: { silk: each, fortune: each }, held, chest, waited: pickWait };
      }
      const types = new Set([...drained, ...Object.keys(plugin.drops), ...compacting ? Object.values(BLOCKS) : []]);
      const chests: { category: NicheChest["category"]; items: ItemCounts }[] = [];
      if (packs) {
        packData = await heldPacks(true);
        // Lo que se quedara en una mochila también entra en el balance.
        for (const pack of packData) for (const type of Object.keys(pack.items)) types.add(type);
      }
      if (niche) {
        const registered = JSON.parse(await orchestrator.query(`SELECT coalesce(json_object_agg(item, total), '{}') FROM
          (SELECT item, sum(count) AS total FROM deposits WHERE project_id = ${Number(project)} GROUP BY item) AS sums`)) as ItemCounts;
        for (const type of Object.keys(registered)) types.add(type);
        types.delete(FILLER);
        if (potions !== null) types.add("minecraft:glass_bottle");
        for (const chest of niche.chests) chests.push({ category: chest.category, items: await chestItems(chest, types) });
        if (supplied) {
          const inHand = {} as Record<Counted, number>;
          const inChests = {} as Record<Counted, number>;
          const singles = [niche.potions, niche.food].filter((c) => c !== undefined);
          for (const [key, item] of Object.entries(COUNTED) as [Counted, string][]) {
            inHand[key] = 0;
            inChests[key] = 0;
            for (const w of workers) inHand[key] += await countItems(server!.rcon, item, w.name);
            for (const { chest: { x, y, z } } of singles) inChests[key] += parseTest(await rcon(`execute if items block ${x} ${y} ${z} container.* ${item}`)) ?? 0;
            for (const chest of niche.chests) {
              for (const command of countCommands(chest, item)) inChests[key] += parseTest(await rcon(command)) ?? 0;
            }
          }
          supplyData = { potions: potions === null ? null : potions + (potions > 0 ? count : 0), food: bread === null ? null : bread + (packs ? START_BREAD * count : 0), inHand, inChests };
        }
        storage = { chests, registered, waited, ...compacting && { compacting }, ...station && { burned: plugin.burned ?? {} },
          ...stoneQuota !== null && { stoneQuota }, ...cobbleQuota !== null && { cobbleQuota } };
      }
      for (const type of types) {
        let total = 0;
        for (const chest of chests) total += chest.items[type] ?? 0;
        for (const [i, w] of workers.entries()) total += (removed[i]![type] ?? 0) + await countItems(server!.rcon, type, w.name);
        for (const pack of packData) total += pack.items[type] ?? 0;
        if (total > 0) collected[type] = total;
      }
      // Las botellas no salen de excavar: se comprueban aparte.
      if (supplied) for (const type of ["minecraft:glass_bottle", BREAD]) delete collected[type];
    });
    for (const w of workers) {
      for (const [i, log] of w.logs.entries()) await attempt(() => copyFile(log, join(dir, `client-${w.name}${i ? `-${i + 1}` : ""}.log`)));
    }
  }

  if (recording) {
    for (const [i, run] of [name, `${name}-2`].entries()) {
      if (i && !restart) break;
      await collect("grabacion-servidor.jsonl", () => compress(join(serverDir, "plugins", "BenchProbe", `${run}.grabacion.jsonl`),
        join(dir, `grabacion-servidor${i ? "-2" : ""}.jsonl.gz`)));
    }
    for (const [i, w] of workers.entries()) {
      // En el relevo y el corte el mismo worker deja dos.
      let sources = tickFiles[i]!.map((path) => path.replace(/client-ticks(?=-[^\\/]*$)/, "grabacion"));
      if (startup) {
        const folder = join(w.gameDir, "config", "grabaciones");
        const found = (() => { try { return readdirSync(folder).sort(); } catch { return []; } })();
        sources = found.map((file) => join(folder, file));
        if (!sources.length) console.warn(`Falta grabacion-${w.name}.jsonl`);
      }
      for (const [part, source] of sources.entries()) {
        await collect(`grabacion-${w.name}.jsonl`, () => compress(source, join(dir, `grabacion-${w.name}${part ? `-${part + 1}` : ""}.jsonl.gz`)));
      }
    }
  }

  const summary = plugin as PluginSummary | null;
  const data = {
    box, test, backpacks: packs ? { each: packs, held: packData } : null, safety: safe ? { room: safe.room, threat: threat as SafetyData["threat"], doorClosed, death: death as SafetyData["death"] } : null, supplies: supplyData as SuppliesData | null, picks: pickData as PicksData | null, storage: storage as StorageData | null, walls: repaired as WallsData | null, ramp: ramp as RampData | null, cutWorker, sinTicks: startup, interrupted: interruptedDone, projectStatus, assignments, sectors, server: events, left,
    drops: summary?.drops ?? {}, collected: collected as ItemCounts, ground: summary?.ground ?? {}, despawned: summary?.despawned ?? {},
    workers: await Promise.all(workers.map(async (w, i) => ({ name: w.name, ticks: (await Promise.all(tickFiles[i]!.map(readTicks))).flat() }))),
  };
  let metrics;
  try {
    metrics = evaluateOrchestrated(data);
  } catch (error) {
    failure ??= error as Error;
    metrics = { valida: false, motivos: [] as string[] };
  }
  const motivos = [...failure ? [failure.message] : [], ...metrics.motivos, ...memory && memory.lowest() < 1.5 * 2 ** 30 ? ["faltó memoria"] : []];
  // TypeScript no sigue las asignaciones hechas dentro de las funciones.
  const restarted = restart as { stopped: number; events: ServerEvent[]; restored: string[] } | null;
  const resumed = restarted && events.slice(restarted.events.length).find((e) => e.type === "break" && !e.cancelled);
  const reinicio = restarted && { segundosHastaRomper: resumed ? Math.round((resumed.ms! - restarted.stopped) / 1e3) : null, repuesto: restarted.restored };
  const result = { ...metrics, ...reinicio && { reinicio }, ...storage ? { deposito: storage } : {}, valida: motivos.length === 0, motivos, msptP95: summary?.msptP95 ?? null, msptMax: summary?.msptMax ?? null,
    memoriaLibreMinimaGB: memory && Math.round(memory.lowest() / 2 ** 30 * 10) / 10 };
  if (failure) await writeFile(join(dir, "fallo.txt"), `${failure.stack ?? failure.message}\n`);
  await writeFile(join(dir, "summary.json"), JSON.stringify(result, null, 2));
  const manifest = {
    ...await environment(join(BENCH_DIR, ".."), java), comando: process.argv.slice(2), grabacion: recording,
    semilla: "1", red: { perfil: "245", ...PROFILE, rttMedido: rtt },
    huellas: { servidor: rehearsal ? {} : await jarHashes(join(serverDir, "plugins")), baritone: basename(baritone) },
    proyecto: { id: project, ...area, activeWorkers: count, ramp: rampMode ? RAMP : null, stoneQuota, cobbleQuota, repairWalls: walls },
    ensayo: rehearsal, arranque: startup, sinComprobar: startup ? UNTICKED : [], prueba: test, workers: count, sectores: `${columns}x${rows}`, alto: height, deposito: chestsPerCategory, picos: picks, cuota: quota, cuotaCobble: secondQuota, compactar: compacting, mochilas: packs, recambio: spares, seguro: sheltering, pociones: potions, comida: bread, paredes: walls, cuenca: BASIN_DEPTH, box, variante: variant.id, inicio: new Date().toISOString(),
    topeSegundos: seconds, toleranciaMs: { antes: TOLERANCE_BEFORE_MS, despues: TOLERANCE_AFTER_MS }, artefactos: hashes,
  };
  const saveManifest = (check: Report | null) =>
    writeFile(join(dir, "manifest.json"), JSON.stringify({ ...manifest, comprobacion: check }, null, 2));
  await saveManifest(null);
  if (recording) {
    await collect("la comprobación de la grabación", async () => {
      const report = await checkRecording(dir);
      console.log(describe(report));
      await saveManifest(report);
    });
  }
  const line = `${name}: ${result.valida ? "válida" : `DESCARTADA: ${motivos.join("; ")}`}`;
  console.log(line);
  console.log(JSON.stringify(result));
  await appendFile(join(session, "sesion.log"), line + "\n");
  return result.valida;
}

let failures = 0;
let rtt: RttSummary | null = null;
try {
  stack = await startStack(orchestratorDll, session);
  for (const w of workers) {
    const created = await stack.api<{ token: string }>("POST", "/workers", { name: w.name });
    await writeFile(w.token, created.token);
  }
  if (!rehearsal) {
    [server, network] = await Promise.all([launchServer(), startNetwork()]);
    memory = watchMemory((free) => {
      for (const game of [watcher, ...workers.map((w) => w.game)]) game?.child.kill();
      cancel(new Error(`freno de memoria: quedan ${(free / 2 ** 30).toFixed(1)} GB libres`));
    });
    await network.apply(PROFILE);
    rtt = await measureRtt(PORTS.client, 10);
    await prepareWorld(server.rcon, [terrain]);
    await rcon(`setworldspawn ${terrain.box.min.x + 8} ${TOP_Y + 1} -40`);
    // Antes que los workers, para verlos desde el principio.
    if (watching) await Promise.race([startWatcher(), interrupted]);
    await Promise.race([Promise.all(workers.map(async (w) => {
      await configureClient(w.gameDir);
      if (startup) await writeWorkerFile(w);
      else w.port = await w.channel.listen();
      await startGame(w);
      console.log(`${w.name} listo`);
    })), interrupted]);
    await sleep(3_000);
  }
  console.log(`${repeats} corrida(s): ${count} workers, ${columns}x${rows} sectores, alto ${height}, prueba ${test}; datos en ${session}`);
  for (let r = 1; r <= repeats && signals === 0; r++) {
    if (!await runOnce(`orq-x${count}-r${r}`)) failures++;
  }
} catch (error) {
  failures++;
  console.error(error);
  await writeFile(join(session, "fallo.txt"), `${(error as Error).stack ?? String(error)}\n`);
  await writeFile(join(session, "summary.json"), JSON.stringify({ valida: false, motivos: [(error as Error).message] }, null, 2));
} finally {
  memory?.stop();
  (watcher as ManagedProcess | null)?.child.kill();
  for (const w of workers) w.channel.send({ type: "quit" });
  // Con `--arranque` no hay a quién pedirle que cierre.
  await Promise.all(workers.map((w) => w.game && waitForExit(w.game, startup ? 0 : 60_000)));
  for (const w of workers) {
    await w.sim?.kill();
    w.channel.close();
  }
  await Promise.all([server?.stop(), network?.stop(), stack?.stop()]);
  removeTokens();
}
process.exit(failures === 0 && signals === 0 ? 0 : 1);
