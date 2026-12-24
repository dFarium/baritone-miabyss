import { execFile } from "node:child_process";
import { createHash } from "node:crypto";
import { appendFile, copyFile, mkdir, readFile, writeFile } from "node:fs/promises";
import { freemem } from "node:os";
import { basename, join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { promisify } from "node:util";
import { ensureArtifact } from "./artifacts.ts";
import { ClientChannel } from "./channel.ts";
import { BARITONE, BENCH_DIR, flag, PORTS } from "./config.ts";
import { collectedFrom, depotSite, evaluateDeposit, PICK, type DepositMetrics } from "./depot.ts";
import { buildAll, CLIENT_DIR, clientCommand, configureClient, installPlugin } from "./gradle.ts";
import { countFreeSlots, countItems, DRAINED, PICKAXE } from "./kit.ts";
import { watchMemory } from "./memory.ts";
import { parseClear, type ClientTick, type ItemCounts, type PluginSummary, type ServerEvent } from "./metrics.ts";
import { PROFILES, startNetwork } from "./network.ts";
import { launch, waitForExit, type ManagedProcess } from "./process.ts";
import { measureRtt } from "./rtt.ts";
import { startServer } from "./server.ts";
import { completeness, corners, evaluateInterruption, evaluateTeam, floors, gameCommand, mayStart, MAX_WORKERS, parsePosition, parseSlow, sectorsOf, strips, teamBox, TESTS,
  type FloorClose, type Interruption, type InterruptionData, type PassTimes, type TeamMetrics, type Test, type WorkerData } from "./team.ts";
import { countSolid, fill, PASS_HEIGHT, prepareTerrain, prepareWorld, teamTerrain, volume, type Box, type Vec3 } from "./terrain.ts";
import { parseVariant, variantDir } from "./variants.ts";

/**
 * Varios workers en un solo servidor, cada uno en una franja contigua de 16 x 32 hecha en dos sectores.
 * Uso: --workers=2 --rep=1, y opcionalmente --pasadas o --alto, --lento=Wn:segundos, --variante y --segundos.
 * Con un solo worker, --prueba=pausa|visita|corte interrumpe la excavación a mitad del segundo sector, y
 * visita-pausa|visita-corte además pausan o matan el juego a mitad de la ida. --prueba=rampa visita el depósito de la
 * superficie sin depositar. --deposito deposita en un cofre en vez de vaciar por RCON, con --prueba=lleno|deposito-corte.
 */
const count = Number(flag("workers") ?? 2);
if (!Number.isInteger(count) || count < 1 || count > MAX_WORKERS) throw new Error(`--workers debe estar entre 1 y ${MAX_WORKERS}`);
const repeats = Number(flag("rep") ?? 1);
if (flag("alto") !== undefined && flag("pasadas") !== undefined) throw new Error("--alto y --pasadas son excluyentes");
const height = Number(flag("alto") ?? PASS_HEIGHT * Number(flag("pasadas") ?? 1));
if (!Number.isInteger(height) || height < 1 || height > 40) throw new Error("El alto (--alto o 5 x --pasadas) debe estar entre 1 y 40");
const passes = Math.ceil(height / PASS_HEIGHT);
const slow = flag("lento") === undefined ? null : parseSlow(flag("lento")!, count);
const pauseOf = (i: number) => slow?.worker === i ? slow.seconds : 0;
const seconds = Number(flag("segundos") ?? 600 * passes);
const test = (flag("prueba") ?? "ninguna") as Test;
if (!TESTS.includes(test)) throw new Error(`--prueba debe ser ${TESTS.join(", ")}`);
if (test !== "ninguna" && count !== 1) throw new Error("--prueba solo se admite con --workers=1");
const useDeposit = process.argv.includes("--deposito");
if (useDeposit && count !== 1) throw new Error("--deposito solo se admite con --workers=1");
if (useDeposit && !["ninguna", "lleno", "deposito-corte"].includes(test)) throw new Error("--deposito solo admite --prueba=ninguna, lleno o deposito-corte");
if (!useDeposit && (test === "lleno" || test === "deposito-corte")) throw new Error(`--prueba=${test} necesita --deposito`);
/** Con `lleno`: casillas que el runner llena de tierra, para que falte sitio a mitad del primer sector. */
const DIRT_SLOTS = 22;
/** Con `deposito-corte`: montones ya recibidos por el cofre cuando se mata el juego. */
const CUT_AFTER_STACKS = 5;
const PAUSE_SECONDS = 15;
const TRAVEL_PAUSE_SECONDS = 10;
/** Bloques que el jugador lleva andados en la ida cuando se le interrumpe. */
const TRAVEL_BLOCKS = 10;
const terrain = teamTerrain(height);
/** La rampa y el cofre, o null si la corrida no los usa. */
const site = useDeposit || test === "rampa" ? depotSite(strips(1, height)[0]!) : null;
const variant = parseVariant(flag("variante") ?? "cartridge-orey");
if (!variant.probe) throw new Error(`bench:team necesita bench-probe, que ${variant.id} no admite`);
const serverDir = variantDir(variant);
const PROFILE = PROFILES["245"];
const PROGRESS_SECONDS = 20;
/** Muestras seguidas sin romper ni recoger nada, sin estar esperando, tras las que se da por atascado. */
const STALL_SAMPLES = 6;

const stamp = new Date().toISOString().slice(0, 16).replace(/[T:]/g, "-");
const session = join(BENCH_DIR, "runs", `${stamp}-equipo-${variant.id}-x${count}${height !== PASS_HEIGHT ? `-h${height}` : ""}${useDeposit ? "-deposito" : ""}${test !== "ninguna" ? `-${test}` : ""}`);
await mkdir(session, { recursive: true });

// Se compila y se prepara la línea de comandos una sola vez, antes de abrir ningún juego.
const baritone = await ensureArtifact(BARITONE);
await buildAll(baritone);
await installPlugin(serverDir, true);
const template = await clientCommand(baritone, join(session, "client-command.json"),
  "-PcontrolPort=0", `-PserverPort=${PORTS.client}`, "-PrunDir=run-team-template");

const ownHashes = Object.fromEntries(await Promise.all(
  [join(serverDir, "plugins", "bench-probe.jar"), join(CLIENT_DIR, "build", "libs", "bench-client-0.1.0.jar")]
    .map(async (path) => [basename(path), createHash("sha256").update(await readFile(path)).digest("hex")] as const)));

interface Worker {
  readonly name: string;
  readonly strip: Box;
  readonly dir: string;
  readonly channel: ClientChannel;
  game: ManagedProcess | null;
  /** Puerto de su canal y registros de sus juegos: tras un corte hay más de uno. */
  port: number;
  readonly logs: string[];
}

const workers: Worker[] = strips(count, height).map((strip, i) => ({
  name: `W${i + 1}`, strip, dir: join(CLIENT_DIR, `run-team-W${i + 1}`), channel: new ClientChannel(), game: null, port: 0, logs: [],
}));

/** Abre el juego de un worker y espera a que entre al servidor. */
async function startGame(w: Worker): Promise<void> {
  const ready = w.channel.expect("ready", 600_000);
  const [java, ...args] = gameCommand(template, w.port, w.dir, w.name);
  const log = join(w.dir, w.logs.length ? `console-${w.logs.length + 1}.log` : "console.log");
  w.logs.push(log);
  const game = launch(java!, args, w.dir, log);
  w.game = game;
  // El cierre de un juego ya descartado no es un fallo.
  void game.exited.then(() => { if (w.game === game) w.channel.fail(`el juego de ${w.name} se cerró; ver ${log}`); });
  await ready;
}

async function copyLogs(w: Worker, dir: string): Promise<void> {
  for (const [i, log] of w.logs.entries()) await copyFile(log, join(dir, `client-${w.name}${i ? `-${i + 1}` : ""}.log`));
}

const [server, network] = await Promise.all([startServer(variant, { maxPlayers: MAX_WORKERS + 2, heap: "2G" }), startNetwork()]);
const { rcon } = server;

const memory = watchMemory((free) => {
  console.error(`Freno de memoria: quedan ${(free / 2 ** 30).toFixed(1)} GB libres. Se cierran todos los juegos.`);
  for (const { game, channel } of workers) {
    game?.child.kill();
    channel.fail("freno de memoria");
  }
});

const run = promisify(execFile);
/** Memoria residente de cada juego, en MB; null si ya no existe. */
const gameMemory = () => Promise.all(workers.map(async ({ game }) => {
  if (!game) return null;
  const { stdout } = await run("tasklist", ["/FI", `PID eq ${game.child.pid}`, "/FO", "CSV", "/NH"]);
  // El último campo es la memoria en KB, con separadores que dependen del idioma.
  const kb = /"([\d.,\s\u00a0]+)\s*K\w*"\s*$/.exec(stdout.trim())?.[1]?.replace(/\D/g, "");
  return kb ? Math.round(Number(kb) / 1024) : null;
}));

const xyz = ({ x, y, z }: Vec3) => [x, y, z];

async function runOnce(name: string): Promise<TeamMetrics & { readonly prueba: Interruption; readonly deposito?: DepositMetrics }> {
  const dir = join(session, name);
  await mkdir(dir, { recursive: true });
  const box = teamBox(workers.map((w) => w.strip));
  const y = terrain.box.max.y + 1;

  // Todos esperan lejos mientras se rehace el terreno.
  for (const w of workers) {
    await rcon.command(`tp ${w.name} ${w.strip.min.x + 8} ${y} -40 0 0`);
    await rcon.command(`effect clear ${w.name}`);
    await rcon.command(`clear ${w.name}`);
  }
  await sleep(500);
  await prepareTerrain(rcon, terrain);
  await rcon.command("gamerule block_drops true");
  if (site) {
    for (const part of site.carve) await fill(rcon, part, "minecraft:air");
    for (const command of site.setup) {
      const reply = await rcon.command(command);
      if (!reply.startsWith("Changed the block")) throw new Error(`No se pudo colocar el cofre: ${reply}`);
    }
  }
  for (const w of workers) {
    for (const command of [
      `gamemode survival ${w.name}`, `tp ${w.name} ${w.strip.min.x + 2.5} ${y} ${w.strip.min.z + 1.5} 0 0`,
      `item replace entity ${w.name} hotbar.0 with ${PICKAXE}`, `effect give ${w.name} minecraft:saturation infinite 0 true`,
      `effect give ${w.name} minecraft:haste ${seconds + 30} 1`,
    ]) await rcon.command(command);
  }
  const given: Record<string, number> = {};
  if (test === "lleno") {
    for (let slot = 0; slot < DIRT_SLOTS; slot++) await rcon.command(`item replace entity ${workers[0]!.name} container.${9 + slot} with minecraft:dirt 64`);
    given["minecraft:dirt"] = 64 * DIRT_SLOTS;
    const got = await countItems(rcon, "minecraft:dirt", workers[0]!.name);
    if (got !== given["minecraft:dirt"]) throw new Error(`El inventario tiene ${got} de tierra y no ${given["minecraft:dirt"]}`);
  }
  const rttBefore = await measureRtt(PORTS.client, 10);
  await rcon.command("bench stop");
  const started = await rcon.command(`bench start ${name}`);
  if (!started.startsWith("ok")) throw new Error(`bench start: ${started}`);
  if (useDeposit) {
    const { x, y, z } = site!.chest;
    const reply = await rcon.command(`bench sink ${x} ${y} ${z}`);
    if (!reply.startsWith("ok")) throw new Error(`bench sink: ${reply}`);
  }

  const removed = workers.map((): Record<string, number> => ({}));
  const sectorsDone = workers.map(() => 0);
  const finishedWorkers = workers.map(() => false);
  /** Los vaciados van en cola; un fallo se conserva y aflora al esperarla. */
  let drains: Promise<void> = Promise.resolve();
  workers.forEach((w, i) => {
    w.channel.onSector = () => {
      sectorsDone[i]!++;
      // Con depósito el worker entrega él mismo.
      if (useDeposit) return;
      // Simula el depósito: lo que este jugador lleva al acabar el sector.
      drains = drains.then(async () => {
        for (const type of DRAINED) removed[i]![type] = (removed[i]![type] ?? 0) + parseClear(await rcon.command(`clear ${w.name} ${type}`));
      });
      drains.catch(() => undefined);
    };
  });

  let start = performance.now();
  const elapsed = () => Number(((performance.now() - start) / 1e3).toFixed(2));
  const passesDone = workers.map(() => 0);
  const floorsDone = workers.map(() => 0);
  /** Pasada en curso de todo el equipo, contada desde 1, y pisos cuyo repaso ya se pidió. */
  let released = 1;
  let reviews = 0;
  const times = workers.map((): { -readonly [K in keyof PassTimes]: PassTimes[K] }[] => [{ inicio: 0, fin: null, piso: null }]);
  const closes: FloorClose[] = [];
  const levels = floors(box);
  let fail: (error: unknown) => void;
  const broken = new Promise<never>((_, reject) => { fail = reject; });
  broken.catch(() => undefined);
  /** Las comprobaciones de piso van en cola; un fallo detiene la corrida. */
  let closing: Promise<void> = Promise.resolve();
  const closeFloor = async (floor: number) => {
    const dirty: string[] = [];
    let total = 0;
    for (const w of workers) {
      const left = await countSolid(rcon, floors(w.strip)[floor]!);
      total += left;
      if (left > 0) dirty.push(`${w.name} (x ${w.strip.min.x}..${w.strip.max.x}): ${left}`);
    }
    const { min, max } = levels[floor]!;
    if (total > 0) throw new Error(`Piso ${floor + 1} (y ${min.y}..${max.y}) sin terminar: ${total} bloques en ${dirty.join(", ")}`);
    const { players } = JSON.parse(await rcon.command("bench status")) as { players: Record<string, { breaks: number }> };
    closes.push({ cerrado: elapsed(), roturas: Object.values(players).reduce((sum, p) => sum + p.breaks, 0) });
    console.log(`  piso ${floor + 1} cerrado a los ${closes.at(-1)!.cerrado} s`);
    if (floor + 1 < passes && mayStart(floor + 2, floorsDone)) {
      released = floor + 2;
      for (const [i, w] of workers.entries()) {
        times[i]!.push({ inicio: elapsed(), fin: null, piso: null });
        w.channel.send({ type: "adelante", pass: floor + 1 });
      }
    }
  };
  workers.forEach((w, i) => {
    w.channel.onPass = () => {
      times[i]![passesDone[i]!]!.fin = elapsed();
      passesDone[i]!++;
      if (passesDone.every((n) => n > reviews)) {
        for (const other of workers) other.channel.send({ type: "repaso", pass: reviews });
        reviews++;
      }
    };
    w.channel.onFloor = () => {
      const floor = floorsDone[i]!;
      times[i]![floor]!.piso = elapsed();
      floorsDone[i]!++;
      if (floorsDone.every((n) => n > floor)) {
        closing = closing.then(() => closeFloor(floor));
        closing.catch(fail);
      }
    };
  });

  const done = workers.map(async (w, i) => {
    try {
      const message = await w.channel.expect("done", (seconds + 30) * 1_000, name);
      // Sin su aviso de pasada los demás esperarían `repaso` hasta el tope.
      if (message.complete !== true) throw new Error(`agotó los ${seconds} s sin terminar`);
      finishedWorkers[i] = true;
      return message;
    } catch (error) {
      throw new Error(`${w.name} (pasada ${released}, ${sectorsDone[i]} sectores hechos): ${(error as Error).message}`);
    }
  });
  start = performance.now();
  const savedFile = (w: Worker) => join(dir, `estado-${w.name}.json`);
  const tickFiles = workers.map((w) => [join(dir, `client-ticks-${w.name}.jsonl`)]);
  const order = (w: Worker, i: number, resume: boolean) => w.channel.send({
    type: "run", id: name, controller: "propio", width: 3, height: PASS_HEIGHT, passes, pause: pauseOf(i), haste: true, seconds, output: tickFiles[i]!.at(-1)!,
    box: corners(w.strip), sectors: sectorsOf(w.strip).map(corners), team: corners(box), saved: savedFile(w), resume,
    ...site && { openings: site.openings },
    ...useDeposit && { depot: { chest: xyz(site!.chest), stand: xyz(site!.stand) } },
  });
  for (const [i, w] of workers.entries()) order(w, i, false);

  let stopped = false;
  let timer: NodeJS.Timeout;
  let current: Promise<void> = Promise.resolve();
  const stalled = workers.map(() => ({ total: -1, samples: 0 }));
  const progress = async () => {
    const status = JSON.parse(await rcon.command("bench status")) as { players: Record<string, { breaks: number; picked: number }>; msptP95: number };
    const line = {
      segundos: Math.round((performance.now() - start) / 1e3), ...status,
      sectores: Object.fromEntries(workers.map((w, i) => [w.name, sectorsDone[i]])),
      pasada: released, pisosCerrados: closes.length,
      memoriaLibreGB: Number((freemem() / 2 ** 30).toFixed(1)), memoriaJuegosMB: await gameMemory(),
    };
    await appendFile(join(dir, "progreso.jsonl"), JSON.stringify(line) + "\n");
    console.log(`  ${line.segundos} s | ${workers.map((w, i) => `${w.name} ${status.players[w.name]?.breaks ?? 0}/${status.players[w.name]?.picked ?? 0} s${sectorsDone[i]}${finishedWorkers[i] ? " fin" : ""}`).join(" | ")} (roturas/objetos, sectores) | pasada ${released} | MSPT p95 ${status.msptP95.toFixed(1)} | libres ${line.memoriaLibreGB} GB | juegos ${line.memoriaJuegosMB.join("/")} MB`);
    for (const [i, w] of workers.entries()) {
      const total = (status.players[w.name]?.breaks ?? 0) + (status.players[w.name]?.picked ?? 0);
      // Quien espera `repaso` o `adelante` no tiene por qué avanzar; su límite lo pone el cliente.
      const idle = finishedWorkers[i] || passesDone[i]! >= released && reviews < passesDone[i]! || floorsDone[i]! >= released;
      const last = stalled[i]!;
      last.samples = !idle && total === last.total ? last.samples + 1 : 0;
      last.total = total;
      if (last.samples >= STALL_SAMPLES + Math.ceil(pauseOf(i) / PROGRESS_SECONDS)) {
        const position = await rcon.command(`data get entity ${w.name} Pos`);
        w.channel.fail(`atascado: ${STALL_SAMPLES * PROGRESS_SECONDS} s sin romper ni recoger; ${position}`);
      }
    }
  };
  const schedule = () => {
    timer = setTimeout(() => {
      // El progreso es informativo: si falla una línea, la corrida sigue.
      current = progress().catch((error: unknown) => console.warn(`Sin progreso: ${(error as Error).message}`))
        .then(() => { if (!stopped) schedule(); });
    }, PROGRESS_SECONDS * 1_000);
  };
  schedule();

  const extra: { -readonly [K in "pause" | "target" | "cutAt" | "saved"]?: InterruptionData[K] } = {};
  const breaksOf = async (w: Worker) => {
    const { players } = JSON.parse(await rcon.command("bench status")) as { players: Record<string, { breaks: number }> };
    return players[w.name]?.breaks ?? 0;
  };
  const pause = async (w: Worker, length: number) => {
    const paused = w.channel.expect("pausado", 10_000, name);
    w.channel.send({ type: "pausar" });
    const { tNanos } = await paused;
    // Las roturas confirmadas antes de parar aún pueden estar en camino.
    await sleep(1_000);
    const before = await breaksOf(w);
    await sleep((length - 1) * 1_000);
    extra.pause = { confirmedNanos: Number(tNanos), breaks: await breaksOf(w) - before };
    const resumed = w.channel.expect("reanudado", 10_000, name);
    w.channel.send({ type: "reanudar" });
    await resumed;
  };
  /** Mata el juego, lo abre de nuevo y retoma con el estado guardado. */
  const cut = async (w: Worker) => {
    const game = w.game!;
    w.game = null;
    w.channel.detach();
    game.child.kill();
    await game.exited;
    extra.cutAt = (await readTicks(tickFiles[0]!.at(-1)!)).length;
    const { x, z } = JSON.parse(await readFile(savedFile(w), "utf8")) as { x: number; z: number };
    if (test === "visita-corte" || test === "deposito-corte") extra.saved = [x, z];
    tickFiles[0]!.push(join(dir, `client-ticks-${w.name}-2.jsonl`));
    await startGame(w);
    order(w, 0, true);
  };
  /** Espera a que el servidor vea al jugador a `blocks` de donde está ahora. */
  const walked = async (w: Worker, blocks: number) => {
    const position = async () => parsePosition(await rcon.command(`data get entity ${w.name} Pos`));
    const [x, , z] = await position();
    for (const deadline = performance.now() + 30_000; ;) {
      const [toX, , toZ] = await position();
      if (Math.hypot(toX - x, toZ - z) >= blocks) return;
      if (performance.now() > deadline) throw new Error(`${w.name} no anduvo ${blocks} bloques en 30 s`);
      await sleep(100);
    }
  };
  /**
   * A mitad del segundo sector, dentro de un carril, se interrumpe la excavación según la prueba. `deposito-corte`
   * no mira los bloques: espera a que el cofre haya recibido unos montones.
   */
  const interrupt = async () => {
    if (test === "ninguna" || test === "lleno") return;
    const w = workers[0]!;
    if (test === "deposito-corte") {
      for (;;) {
        const { deposits } = JSON.parse(await rcon.command("bench status")) as { deposits: number };
        if (deposits >= CUT_AFTER_STACKS) break;
        if (stopped) return;
        await sleep(50);
      }
      console.log(`  ${test} a los ${elapsed()} s`);
      await cut(w);
      return;
    }
    const half = 1.5 * volume(sectorsOf(w.strip)[0]!);
    while (await breaksOf(w) < half) {
      if (stopped) return;
      await sleep(250);
    }
    console.log(`  ${test} a los ${elapsed()} s`);
    if (test === "pausa") await pause(w, PAUSE_SECONDS);
    else if (test === "corte") await cut(w);
    else {
      // La esquina de la entrada del primer sector, el punto despejado más alejado; con `rampa`, junto al cofre.
      extra.target = test === "rampa" ? [site!.stand.x, site!.stand.z, site!.stand.y] : [w.strip.min.x + 0.5, w.strip.min.z + 0.5];
      // Si se mata el juego, la visita se pierde con él y no se reenvía.
      const visited = test === "visita-corte" ? null : w.channel.expect("visitado", 90_000, name);
      // Si falla algo antes de esperarla, ese es el error que interesa.
      visited?.catch(() => undefined);
      const [x, z, targetY] = extra.target;
      w.channel.send({ type: "visita", x, z, ...targetY !== undefined && { y: targetY } });
      if (test === "visita-pausa" || test === "visita-corte") await walked(w, TRAVEL_BLOCKS);
      if (test === "visita-pausa") await pause(w, TRAVEL_PAUSE_SECONDS);
      if (test === "visita-corte") await cut(w);
      await visited;
    }
  };

  let messages;
  try {
    [messages] = await Promise.race([Promise.all([Promise.all(done), interrupt()]), broken]);
    // El último piso se cierra después de que terminen los juegos.
    await closing;
  } finally {
    stopped = true;
    clearTimeout(timer!);
    await current;
    for (const w of workers) w.channel.onSector = w.channel.onPass = w.channel.onFloor = () => undefined;
  }
  await drains;
  // Las últimas roturas siguen en camino.
  await sleep(1_500);
  const gameMB = await gameMemory();
  const plugin = JSON.parse(await rcon.command("bench stop")) as PluginSummary;
  const data: WorkerData[] = [];
  let inventory: ItemCounts = {};
  for (const [i, w] of workers.entries()) {
    let collected: Record<string, number> = {};
    const types = new Set([...DRAINED, ...Object.keys(plugin.drops), ...Object.keys(plugin.deposited ?? {}), ...Object.keys(given)]);
    for (const type of types) {
      const total = (removed[i]![type] ?? 0) + await countItems(rcon, type, w.name);
      if (total > 0) collected[type] = total;
    }
    if (useDeposit) {
      // Hasta aquí es el inventario final; con depósito lo recogido es eso más el cofre, menos lo que dio el runner.
      inventory = { ...collected, [PICK]: await countItems(rcon, PICK, w.name) };
      collected = { ...collectedFrom(collected, plugin.deposited ?? {}, given) };
    }
    const message = messages[i]!;
    const parts = await Promise.all(tickFiles[i]!.map(readTicks));
    const cut = parts.length > 1;
    data.push({
      name: w.name, strip: w.strip, ticks: parts.flat(), collected: collected as ItemCounts,
      // Tras un corte el cliente solo sabe cuándo arrancó el segundo juego: vale el primer tick del primero.
      startNanos: cut ? parts[0]![0]!.tNanos - 5e7 : Number(message.startNanos), endNanos: Number(message.endNanos),
      offSeconds: cut ? (parts[1]![0]!.tNanos - parts[0]!.at(-1)!.tNanos) / 1e9 - 0.05 : 0,
      complete: message.complete === true, abandoned: Number(message.abandoned),
      left: await countSolid(rcon, w.strip), freeSlots: await countFreeSlots(rcon, w.name), passes: times[i]!,
    });
  }
  const rttAfter = await measureRtt(PORTS.client, 10);
  const serverPath = join(serverDir, "plugins", "BenchProbe", `${name}.jsonl`);
  const events = (await readFile(serverPath, "utf8")).trim().split("\n").filter(Boolean).map((l) => JSON.parse(l) as ServerEvent);
  const evaluated = evaluateTeam({
    workers: data, floors: closes, server: events, plugin, lowestFree: memory.lowest(),
    rtt: { expected: PROFILE.rtt, measured: [rttBefore.median, rttAfter.median] },
  });
  const interruption = evaluateInterruption({ tipo: test, ticks: data[0]!.ticks, startNanos: data[0]!.startNanos, server: events, ...extra });
  const deposit = useDeposit ? evaluateDeposit({
    ticks: data[0]!.ticks, server: events, given, inventory, deposited: plugin.deposited ?? {},
    sectors: sectorsOf(workers[0]!.strip).length * passes, full: test === "lleno", cutAt: extra.cutAt,
  }) : null;
  const motivos = [...evaluated.motivos, ...count === 1 ? [...interruption.motivos, ...completeness(evaluated)] : [], ...deposit?.motivos ?? []];
  const metrics = { ...evaluated, valida: motivos.length === 0, motivos, prueba: interruption.prueba, ...deposit && { deposito: deposit.deposito } };
  await copyFile(serverPath, join(dir, "server-events.jsonl"));
  for (const w of workers) await copyLogs(w, dir);
  await writeFile(join(dir, "summary.json"), JSON.stringify(metrics, null, 2));
  await writeFile(join(dir, "manifest.json"), JSON.stringify({
    prueba: test, workers: count, pasadas: passes, alto: height, lento: slow, variante: variant.id, inicio: new Date().toISOString(), topeSegundos: seconds, rttMs: [rttBefore, rttAfter],
    deposito: useDeposit
      ? { ...site, dado: given, nota: "cofre sin fondo (bench sink)" }
      : { retirado: Object.fromEntries(workers.map((w, i) => [w.name, removed[i]])), nota: "vaciado por RCON al acabar cada sector" },
    memoriaJuegosMB: gameMB, carga: plugin,
    artefactos: { ...Object.fromEntries([variant.jar, ...variant.plugins.map((p) => p.artifact), BARITONE].map((a) => [a.file, "sha1" in a ? `sha1:${a.sha1}` : a.sha256])), ...ownHashes },
  }, null, 2));
  return metrics;
}

/** Los ticks escritos; un juego matado puede dejar la última línea a medias. */
async function readTicks(path: string): Promise<ClientTick[]> {
  const lines = (await readFile(path, "utf8")).split("\n");
  lines.pop();
  return lines.map((l) => JSON.parse(l) as ClientTick);
}

/** Tras un fallo: detiene a todos, que guardan sus ticks, y junta lo que haya para diagnosticar. */
async function rescue(name: string, error: unknown): Promise<void> {
  const dir = join(session, name);
  const attempt = async (step: () => Promise<unknown>) => {
    try { await step(); } catch (cause) { console.warn(`No se pudo guardar parte del diagnóstico: ${(cause as Error).message}`); }
  };
  await mkdir(dir, { recursive: true });
  await attempt(() => writeFile(join(dir, "fallo.txt"), `${(error as Error).stack ?? String(error)}\n`));
  for (const w of workers) w.channel.send({ type: "abort" });
  await sleep(2_000);
  await attempt(async () => writeFile(join(dir, "carga.json"), await rcon.command("bench stop")));
  await attempt(() => copyFile(join(serverDir, "plugins", "BenchProbe", `${name}.jsonl`), join(dir, "server-events.jsonl")));
  for (const w of workers) await attempt(() => copyLogs(w, dir));
  console.error(`Diagnóstico en ${dir}`);
}

let failures = 0;
let running: string | null = null;
try {
  await network.apply(PROFILE);
  await prepareWorld(rcon, [terrain]);
  await rcon.command("setworldspawn 24 63 -40");
  await Promise.all(workers.map(async (w) => {
    await configureClient(w.dir);
    w.port = await w.channel.listen();
    await startGame(w);
    console.log(`${w.name} listo`);
  }));
  await sleep(3_000);
  console.log(`${repeats} corridas con ${count} workers y ${passes} pasada(s) (y ${terrain.box.min.y} a ${terrain.box.max.y}), datos en ${session}`);
  for (let r = 1; r <= repeats; r++) {
    const name = `equipo-x${count}-r${r}`;
    running = name;
    const m = await runOnce(name);
    running = null;
    const objects = Object.entries(m.objetos).map(([type, o]) => `${type.replace("minecraft:", "")} ${o.soltados}/${o.recogidos}/${o.suelo}/${o.desaparecidos}${o.perdidos ? ` (descuadre ${o.perdidos})` : ""}`).join(", ");
    if (count === 1) console.log(JSON.stringify(m.prueba));
    if (m.deposito) console.table(m.deposito.viajes);
    const line = `${name}: ${m.bloquesPorSegundoSumados} b/s sumados en ${m.segundos} s | restos ${m.restos} | fuera del área ${m.fueraDelArea} | objetos ${objects} (soltados/recogidos/suelo/desaparecidos) | TPS ${m.tps} | MSPT p95 ${m.msptP95}, máx ${m.msptMax} | libre mín ${m.memoriaLibreMinimaGB} GB${m.valida ? "" : ` | DESCARTADA: ${m.motivos.join("; ")}`}`;
    console.log(line);
    console.table(m.workers.map(({ pasadas, ...w }) => ({ ...w, pasadas: pasadas.map((t) => `${t.inicio}-${t.fin}/${t.piso}`).join(" ") })));
    console.table(m.pisos);
    await appendFile(join(session, "sesion.log"), line + "\n");
    if (!m.valida) failures++;
  }
} catch (error) {
  failures++;
  console.error(error);
  if (running) await rescue(running, error);
} finally {
  memory.stop();
  for (const w of workers) w.channel.send({ type: "quit" });
  // Los que no se cierren en un minuto se terminan.
  await Promise.all(workers.map((w) => w.game && waitForExit(w.game, 60_000)));
  for (const w of workers) w.channel.close();
  await Promise.all([server.stop(), network.stop()]);
}
process.exit(failures === 0 ? 0 : 1);
