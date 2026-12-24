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
import { buildAll, CLIENT_DIR, clientCommand, configureClient, installPlugin } from "./gradle.ts";
import { countFreeSlots, countItems, DRAINED, PICKAXE } from "./kit.ts";
import { watchMemory } from "./memory.ts";
import { parseClear, type ClientTick, type ItemCounts, type PluginSummary, type ServerEvent } from "./metrics.ts";
import { PROFILES, startNetwork } from "./network.ts";
import { launch, waitForExit, type ManagedProcess } from "./process.ts";
import { measureRtt } from "./rtt.ts";
import { startServer } from "./server.ts";
import { corners, evaluateTeam, floors, gameCommand, mayStart, MAX_WORKERS, parseSlow, sectorsOf, strips, teamBox, type FloorClose, type PassTimes, type TeamMetrics } from "./team.ts";
import { countSolid, PASS_HEIGHT, prepareTerrain, prepareWorld, teamTerrain, type Box } from "./terrain.ts";
import { parseVariant, variantDir } from "./variants.ts";

/**
 * Varios workers en un solo servidor, cada uno en una franja contigua de 16 x 32 hecha en dos sectores.
 * Uso: --workers=2 --rep=1, y opcionalmente --pasadas o --alto, --lento=Wn:segundos, --variante y --segundos.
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
const terrain = teamTerrain(height);
const variant = parseVariant(flag("variante") ?? "cartridge-orey");
if (!variant.probe) throw new Error(`bench:team necesita bench-probe, que ${variant.id} no admite`);
const serverDir = variantDir(variant);
const PROFILE = PROFILES["245"];
const PROGRESS_SECONDS = 20;
/** Muestras seguidas sin romper ni recoger nada, sin estar esperando, tras las que se da por atascado. */
const STALL_SAMPLES = 6;

const stamp = new Date().toISOString().slice(0, 16).replace(/[T:]/g, "-");
const session = join(BENCH_DIR, "runs", `${stamp}-equipo-${variant.id}-x${count}${height !== PASS_HEIGHT ? `-h${height}` : ""}`);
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
}

const workers: Worker[] = strips(count, height).map((strip, i) => ({
  name: `W${i + 1}`, strip, dir: join(CLIENT_DIR, `run-team-W${i + 1}`), channel: new ClientChannel(), game: null,
}));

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
  const { stdout } = await run("tasklist", ["/FI", `PID eq ${game!.child.pid}`, "/FO", "CSV", "/NH"]);
  // El último campo es la memoria en KB, con separadores que dependen del idioma.
  const kb = /"([\d.,\s\u00a0]+)\s*K\w*"\s*$/.exec(stdout.trim())?.[1]?.replace(/\D/g, "");
  return kb ? Math.round(Number(kb) / 1024) : null;
}));

async function runOnce(name: string): Promise<TeamMetrics> {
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
  for (const w of workers) {
    for (const command of [
      `gamemode survival ${w.name}`, `tp ${w.name} ${w.strip.min.x + 2.5} ${y} ${w.strip.min.z + 1.5} 0 0`,
      `item replace entity ${w.name} hotbar.0 with ${PICKAXE}`, `effect give ${w.name} minecraft:saturation infinite 0 true`,
      `effect give ${w.name} minecraft:haste ${seconds + 30} 1`,
    ]) await rcon.command(command);
  }
  const rttBefore = await measureRtt(PORTS.client, 10);
  await rcon.command("bench stop");
  const started = await rcon.command(`bench start ${name}`);
  if (!started.startsWith("ok")) throw new Error(`bench start: ${started}`);

  const removed = workers.map((): Record<string, number> => ({}));
  const sectorsDone = workers.map(() => 0);
  const finishedWorkers = workers.map(() => false);
  /** Los vaciados van en cola; un fallo se conserva y aflora al esperarla. */
  let drains: Promise<void> = Promise.resolve();
  workers.forEach((w, i) => {
    w.channel.onSector = () => {
      sectorsDone[i]!++;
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
  for (const [i, w] of workers.entries()) {
    w.channel.send({
      type: "run", id: name, controller: "propio", width: 3, height: PASS_HEIGHT, passes, pause: pauseOf(i), haste: true, seconds, output: join(dir, `client-ticks-${w.name}.jsonl`),
      box: corners(w.strip), sectors: sectorsOf(w.strip).map(corners), team: corners(box),
    });
  }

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

  let messages;
  try {
    messages = await Promise.race([Promise.all(done), broken]);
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
  const data = [];
  for (const [i, w] of workers.entries()) {
    const collected: Record<string, number> = {};
    for (const type of new Set([...DRAINED, ...Object.keys(plugin.drops)])) {
      const total = (removed[i]![type] ?? 0) + await countItems(rcon, type, w.name);
      if (total > 0) collected[type] = total;
    }
    const message = messages[i]!;
    const ticks = (await readFile(join(dir, `client-ticks-${w.name}.jsonl`), "utf8")).trim().split("\n").filter(Boolean).map((l) => JSON.parse(l) as ClientTick);
    data.push({
      name: w.name, strip: w.strip, ticks, collected: collected as ItemCounts,
      startNanos: Number(message.startNanos), endNanos: Number(message.endNanos),
      complete: message.complete === true, abandoned: Number(message.abandoned),
      left: await countSolid(rcon, w.strip), freeSlots: await countFreeSlots(rcon, w.name), passes: times[i]!,
    });
  }
  const rttAfter = await measureRtt(PORTS.client, 10);
  const serverPath = join(serverDir, "plugins", "BenchProbe", `${name}.jsonl`);
  const events = (await readFile(serverPath, "utf8")).trim().split("\n").filter(Boolean).map((l) => JSON.parse(l) as ServerEvent);
  const metrics = evaluateTeam({
    workers: data, floors: closes, server: events, plugin, lowestFree: memory.lowest(),
    rtt: { expected: PROFILE.rtt, measured: [rttBefore.median, rttAfter.median] },
  });
  await copyFile(serverPath, join(dir, "server-events.jsonl"));
  for (const w of workers) await copyFile(join(w.dir, "console.log"), join(dir, `client-${w.name}.log`));
  await writeFile(join(dir, "summary.json"), JSON.stringify(metrics, null, 2));
  await writeFile(join(dir, "manifest.json"), JSON.stringify({
    workers: count, pasadas: passes, alto: height, lento: slow, variante: variant.id, inicio: new Date().toISOString(), topeSegundos: seconds, rttMs: [rttBefore, rttAfter],
    deposito: { retirado: Object.fromEntries(workers.map((w, i) => [w.name, removed[i]])), nota: "vaciado por RCON al acabar cada sector" },
    memoriaJuegosMB: gameMB, carga: plugin,
    artefactos: { ...Object.fromEntries([variant.jar, ...variant.plugins.map((p) => p.artifact), BARITONE].map((a) => [a.file, "sha1" in a ? `sha1:${a.sha1}` : a.sha256])), ...ownHashes },
  }, null, 2));
  return metrics;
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
  for (const w of workers) await attempt(() => copyFile(join(w.dir, "console.log"), join(dir, `client-${w.name}.log`)));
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
    const ready = w.channel.expect("ready", 600_000);
    const [java, ...args] = gameCommand(template, await w.channel.listen(), w.dir, w.name);
    w.game = launch(java!, args, w.dir, join(w.dir, "console.log"));
    void w.game.exited.then(() => w.channel.fail(`el juego de ${w.name} se cerró; ver ${join(w.dir, "console.log")}`));
    await ready;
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
