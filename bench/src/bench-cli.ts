import { createHash } from "node:crypto";
import { appendFile, copyFile, mkdir, open, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { createServer, type Socket } from "node:net";
import { basename, join } from "node:path";
import { createInterface } from "node:readline";
import { setTimeout as sleep } from "node:timers/promises";
import { parseProbe, type ProbeEvent } from "./analyze.ts";
import { ensureArtifact } from "./artifacts.ts";
import { BARITONE, BENCH_DIR, flag, HOST, MINECRAFT_VERSION, PORTS, TOXIPROXY } from "./config.ts";
import { buildAll, CLIENT_DIR, CLIENT_RUN, gradle, installPlugin, configureClient, PROBE_DIR, type GradleRun } from "./gradle.ts";
import { PICKAXE } from "./kit.ts";
import { aggregate, evaluate, parseGameTime, parseTickP95, type ClientTick, type PluginSummary, type RunData, type RunMetrics, type ServerEvent, type ServerLoad } from "./metrics.ts";
import { PROFILES, startNetwork } from "./network.ts";
import type { Rcon } from "./rcon.ts";
import { measureRtt } from "./rtt.ts";
import { PHASES, type Scenario } from "./scenarios.ts";
import { startServer } from "./server.ts";
import { countSolid, parseTest, prepareTerrain, prepareWorld, seededRandom, solidBox, TERRAINS, volume } from "./terrain.ts";
import { parseVariant, variantDir } from "./variants.ts";

type Message = { readonly type: string; readonly [key: string]: unknown };

/** Canal con `bench-client`: líneas JSON por la interfaz local. */
class ClientChannel {
  #socket: Socket | null = null;
  #waiting: { type: string; id: string | undefined; resolve(m: Message): void; reject(e: Error): void } | null = null;
  #server = createServer((socket) => {
    this.#socket = socket;
    socket.on("error", () => undefined);
    socket.on("close", () => this.fail("el cliente cerró la conexión"));
    // readline repite los errores del socket en su propia interfaz: al cerrarse, el juego puede cortar la conexión.
    createInterface({ input: socket }).on("error", () => undefined).on("line", (line) => this.#receive(JSON.parse(line) as Message));
  });
  onMove: (message: Message) => void = () => undefined;

  async listen(): Promise<number> {
    await new Promise<void>((resolve) => this.#server.listen(0, HOST, resolve));
    return (this.#server.address() as { port: number }).port;
  }
  #receive(message: Message): void {
    if (message.type === "move") this.onMove(message);
    else if (message.type === "error") this.fail(String(message.message));
    else if (this.#waiting?.type === message.type && this.#waiting.id === message.id) { this.#waiting.resolve(message); this.#waiting = null; }
  }
  fail(reason: string): void {
    this.#waiting?.reject(new Error(reason));
    this.#waiting = null;
  }
  expect(type: string, timeoutMs: number, id?: string): Promise<Message> {
    return new Promise<Message>((resolve, reject) => {
      const timer = setTimeout(() => this.fail(`el cliente no envió "${type}" a tiempo`), timeoutMs);
      this.#waiting = {
        type, id,
        resolve: (m) => { clearTimeout(timer); resolve(m); },
        reject: (e) => { clearTimeout(timer); reject(e); },
      };
    });
  }
  send(message: Message): void { this.#socket?.write(JSON.stringify(message) + "\n"); }
  get connected(): boolean { return this.#socket !== null && !this.#socket.destroyed; }
  close(): void { this.#socket?.destroy(); this.#server.close(); }
}

/** Lee lo nuevo del registro de `mining-probe` sin releer la sesión entera. */
class ProbeTail {
  #offset = 0;
  #rest = "";
  readonly #dir = join(CLIENT_RUN, "mining-probe");
  async clear(): Promise<void> { await rm(this.#dir, { recursive: true, force: true }); }
  async read(): Promise<string> {
    const [name] = await readdir(this.#dir).catch(() => [] as string[]);
    if (!name) return "";
    const file = await open(join(this.#dir, name));
    try {
      const { size } = await file.stat();
      const buffer = Buffer.alloc(size - this.#offset);
      await file.read(buffer, 0, buffer.length, this.#offset);
      // Corta en el último salto de línea: así nunca parte un carácter ni un evento.
      const end = buffer.lastIndexOf(10) + 1;
      this.#offset += end;
      return buffer.subarray(0, end).toString();
    } finally {
      await file.close();
    }
  }
  /** Espera a que el registro cubra hasta `untilNanos` y devuelve los eventos desde la lectura anterior. */
  async until(untilNanos: number): Promise<{ text: string; events: ProbeEvent[] }> {
    let text = "";
    for (let attempt = 0; attempt < 50; attempt++) {
      text += await this.read();
      const last = /"tNanos":(\d+)[^\n]*\n$/.exec(text.slice(-20_000));
      if (last && Number(last[1]) >= untilNanos) return { text, events: parseProbe(text) };
      await sleep(200);
    }
    throw new Error("El registro de mining-probe no avanzó");
  }
}

const phaseName = flag("fase") ?? "A";
const phase = PHASES[phaseName];
if (!phase) throw new Error(`Fase desconocida: ${phaseName}. Opciones: ${Object.keys(PHASES).join(", ")}`);
/** Uno o varios textos separados por comas. */
const only = flag("solo")?.split(",");
const seconds = flag("segundos");
const repeats = Number(flag("rep") ?? 3);
const seed = Number(flag("semilla") ?? Date.now() % 1_000_000);
const variant = parseVariant(flag("variante") ?? "paper");
const suffix = variant.id === "paper" ? "" : `-${variant.id}`;
const serverDir = variantDir(variant);
const scenarios = phase.map((s) => ({ ...s, id: s.id + suffix }))
  .filter((s) => !only || only.some((text) => s.id.includes(text))).map((s) => seconds ? { ...s, seconds: Number(seconds) } : s);
if (scenarios.length === 0) throw new Error(`Ningún escenario contiene "${only}"`);

const random = seededRandom(seed);
const shuffled = <T>(items: readonly T[]): T[] =>
  items.map((item) => [random(), item] as const).sort((a, b) => a[0] - b[0]).map(([, item]) => item);

const stamp = new Date().toISOString().slice(0, 16).replace(/[T:]/g, "-");
const session = flag("sesion") ?? join(BENCH_DIR, "runs", `${stamp}-${phaseName}${suffix}`);
/** `--parte=i/n`: lo lanza `parallel-cli`, que ya compiló, y solo hace su parte de las corridas. */
const [part, parts] = (flag("parte") ?? "0/1").split("/").map(Number) as [number, number];
const isPart = parts > 1 || process.send !== undefined;
await mkdir(session, { recursive: true });

const baritone = await ensureArtifact(BARITONE);
if (!isPart) await buildAll(baritone);
if (variant.probe) await installPlugin(serverDir, true);

/** Los jars propios cambian durante el desarrollo: su hash dice con qué código se midió. */
const ownHashes = Object.fromEntries(await Promise.all([
  ...(variant.probe ? [join(serverDir, "plugins", "bench-probe.jar")] : []),
  join(CLIENT_DIR, "build", "libs", "bench-client-0.1.0.jar"),
  join(PROBE_DIR, "build", "26.3", "libs", "mining-probe-mc26.3-0.1.2.jar"),
].map(async (path) => [basename(path), createHash("sha256").update(await readFile(path)).digest("hex")] as const)));

const probe = new ProbeTail();
await probe.clear();
const channel = new ClientChannel();
const controlPort = await channel.listen();
const [server, network] = await Promise.all([startServer(variant), startNetwork()]);
const { rcon } = server;
let client: GradleRun | null = null;

/** `clear` con 0 solo cuenta. El pico no lleva Toque de seda: la piedra suelta cobblestone. */
async function countItems(rcon: Rcon, item = "minecraft:cobblestone"): Promise<number> {
  const reply = await rcon.command(`clear @a ${item} 0`);
  if (/^No items were found/.test(reply)) return 0;
  const found = /^Found (\d+) matching/.exec(reply);
  if (!found) throw new Error(`No se pudo contar el inventario: ${reply}`);
  return Number(found[1]);
}

/** Hueco por hueco: el inventario entero por `data get` puede no caber en una respuesta RCON. */
async function countFreeSlots(rcon: Rcon): Promise<number> {
  let free = 0;
  for (let slot = 0; slot < 36; slot++) {
    if (parseTest(await rcon.command(`execute if items entity @a[limit=1] container.${slot} *`)) === null) free++;
  }
  return free;
}

async function runOnce(scenario: Scenario, name: string): Promise<RunMetrics> {
  const { box } = TERRAINS[scenario.terrain];
  const dir = join(session, name);
  await mkdir(dir, { recursive: true });
  await network.apply(PROFILES[scenario.profile]);
  // Con jitter, la mediana de 10 muestras baila demasiado para el margen del 5 %.
  const rttSamples = PROFILES[scenario.profile].jitter > 0 ? 40 : 10;
  const rttBefore = await measureRtt(PORTS.client, rttSamples);

  // El jugador espera lejos mientras se rehace el terreno: no queda enterrado ni recibe miles de cambios cercanos.
  await rcon.command(`tp @a ${box.min.x + 24} ${box.max.y + 1} -40 0 0`);
  await rcon.command("effect clear @a");
  await rcon.command("clear @a");
  await sleep(500);
  await prepareTerrain(rcon, TERRAINS[scenario.terrain]);
  await rcon.command(`gamerule block_drops ${scenario.drops === true}`);
  const x = box.min.x + 3.5, y = box.max.y + 1, z = box.min.z + 3.5;
  for (const command of [
    "gamemode survival @a", `tp @a ${x} ${y} ${z} 0 0`, `item replace entity @a hotbar.0 with ${PICKAXE}`,
    "effect give @a minecraft:saturation infinite 0 true",
    // El margen cubre la espera inicial: la ventana medida queda entera dentro del efecto.
    ...(scenario.haste ? [`effect give @a minecraft:haste ${scenario.seconds + 20} 1`] : []),
  ]) await rcon.command(command);
  await probe.read();

  if (variant.probe) {
    await rcon.command("bench stop");
    const started = await rcon.command(`bench start ${name}`);
    if (!started.startsWith("ok")) throw new Error(`bench start: ${started}`);
  }
  // Sin bench-probe, el TPS sale del reloj del juego entre dos consultas.
  const clockStart = variant.probe ? null : await gameClock();
  const ticksPath = join(dir, "client-ticks.jsonl");
  const finished = channel.expect("done", (scenario.seconds + 30) * 1_000, name);
  // El teletransporte no pasa por la latencia: sin esta espera adelanta a las últimas roturas y el servidor las rechaza.
  const { rtt: nominal, jitter } = PROFILES[scenario.profile];
  channel.onMove = ({ x, y, z }) => void sleep(nominal + jitter + 100).then(() => rcon.command(`tp @a ${x} ${y} ${z}`));
  channel.send({
    type: "run", id: name, controller: scenario.controller, width: scenario.width ?? 0, height: scenario.height ?? 3, haste: scenario.haste, seconds: scenario.seconds, output: ticksPath,
    box: [box.min.x, box.min.y, box.min.z, box.max.x, box.max.y, box.max.z],
  });
  const done = await finished;
  // `tick query` solo resume los últimos 100 ticks (5 s): se consulta al acabar la ventana, y ese p95
  // no cubre el resto de la corrida, a diferencia del de bench-probe.
  const msptP95 = variant.probe ? null : parseTickP95(await rcon.command("tick query"));
  // Las últimas roturas siguen en camino.
  await sleep(1_500);
  let load: ServerLoad;
  let plugin: PluginSummary | null = null;
  if (clockStart) {
    const end = await gameClock();
    const ticks = clockStart.ticks === null || end.ticks === null ? null : end.ticks - clockStart.ticks;
    load = { ticks, seconds: (end.at - clockStart.at) / 1e3, msptP95 };
  } else {
    load = plugin = JSON.parse(await rcon.command("bench stop")) as PluginSummary;
  }
  const collected = scenario.drops && !plugin ? await countItems(rcon) : null;
  let items: RunData["items"];
  if (scenario.drops && plugin) {
    const inventory: Record<string, number> = {};
    for (const type of Object.keys(plugin.drops)) inventory[type] = await countItems(rcon, type);
    items = { dropped: plugin.drops, inventory, ground: plugin.ground };
  }
  const freeSlots = scenario.drops ? await countFreeSlots(rcon) : undefined;
  const missing = volume(box) - await countSolid(rcon, box);
  const around = solidBox(box);
  const outsideWorld = variant.probe ? undefined : volume(around) - await countSolid(rcon, around) - missing;
  const startNanos = Number(done.startNanos), endNanos = Number(done.endNanos);
  const { text, events } = await probe.until(endNanos + 1e9);
  const rttAfter = await measureRtt(PORTS.client, rttSamples);

  const lines = async <T>(path: string) => (await readFile(path, "utf8")).trim().split("\n").filter(Boolean).map((l) => JSON.parse(l) as T);
  const serverPath = join(serverDir, "plugins", "BenchProbe", `${name}.jsonl`);
  const metrics = evaluate({
    box, haste: scenario.haste, startNanos, endNanos, probe: events, plugin: load, missing, collected,
    refills: variant.repone, ...(items ? { items } : {}), ...(freeSlots === undefined ? {} : { freeSlots }), ...(outsideWorld === undefined ? {} : { outsideWorld }),
    complete: done.complete === true,
    ticks: await lines<ClientTick>(ticksPath), server: variant.probe ? await lines<ServerEvent>(serverPath) : null,
    rtt: { expected: PROFILES[scenario.profile].rtt, measured: [rttBefore.median, rttAfter.median] },
  });
  if (variant.probe) await copyFile(serverPath, join(dir, "server-events.jsonl"));
  await writeFile(join(dir, "client-events.jsonl"), text);
  await writeFile(join(dir, "summary.json"), JSON.stringify(metrics, null, 2));
  await writeFile(join(dir, "manifest.json"), JSON.stringify({
    escenario: scenario, semilla: seed, instancias: parts, inicio: new Date().toISOString(), minecraft: MINECRAFT_VERSION, startNanos, endNanos,
    rttMs: [rttBefore, rttAfter], variante: variant.id, plugin, carga: load, faltan: missing,
    artefactos: {
      ...Object.fromEntries([variant.jar, ...variant.plugins.map((p) => p.artifact), TOXIPROXY, BARITONE]
        .map((a) => [a.file, "sha1" in a ? `sha1:${a.sha1}` : a.sha256])),
      ...ownHashes,
    },
  }, null, 2));
  return metrics;
}

async function gameClock(): Promise<{ ticks: number | null; at: number }> {
  const before = performance.now();
  const ticks = parseGameTime(await rcon.command("time query gametime"));
  // El punto medio descuenta lo que tarda la consulta.
  return { ticks, at: (before + performance.now()) / 2 };
}

/** `rafaga` se resume sin los traslados, que no son minado; `bruto` guarda también su ritmo total. */
const results = new Map<string, number[]>();
const raw = new Map<string, number[]>();
const discarded: { corrida: string; motivo: string }[] = [];
let failures = 0;
try {
  await prepareWorld(rcon);
  await rcon.command("setworldspawn 24 63 -40");
  const ready = channel.expect("ready", 300_000);
  await configureClient(CLIENT_RUN);
  client = await gradle(CLIENT_DIR, "benchClient", `-PbaritoneJar=${baritone}`, `-PcontrolPort=${controlPort}`, `-PserverPort=${PORTS.client}`, `-PrunDir=${basename(CLIENT_RUN)}`);
  client.exit.then(() => channel.fail("el juego se cerró")).catch(() => undefined);
  await ready;
  if (process.send) {
    const go = new Promise((resolve) => process.once("message", resolve));
    process.send("listo");
    await go;
    process.disconnect();
  }
  await sleep(3_000);

  const queue = Array.from({ length: repeats }, (_, r) => shuffled(scenarios).map((scenario) => ({ scenario, r: r + 1, attempt: 1 }))).flat()
    .filter((_, i) => i % parts === part);
  const total = queue.length;
  console.log(`${total} corridas, semilla ${seed}, datos en ${session}`);
  for (let i = 1, item; (item = queue.shift()); i++) {
    const { scenario, r, attempt } = item;
    const name = `${scenario.id}-r${r}${attempt > 1 ? `-intento${attempt}` : ""}`;
    let detail: string;
    let valid = false;
    try {
      const m = await runOnce(scenario, name);
      valid = m.valida;
      if (valid) raw.set(scenario.id, [...(raw.get(scenario.id) ?? []), m.bloquesPorSegundo]);
      else discarded.push({ corrida: name, motivo: m.motivos.join("; ") });
      if (valid) results.set(scenario.id, [...(results.get(scenario.id) ?? []), scenario.controller === "rafaga" ? m.bloquesPorSegundoActivo : m.bloquesPorSegundo]);
      detail = `${m.bloquesPorSegundo} b/s${scenario.controller === "rafaga" ? ` (${m.bloquesPorSegundoActivo} sin traslados)` : ""}`
        + ` | ${JSON.stringify(m.ticks)} | revertidas ${(m.revertidas * 100).toFixed(1)} %${m.restos === null ? "" : ` | restos ${m.restos}`}${m.recogidoPct === null ? "" : ` | recogido ${m.recogidoPct} %`}${m.objetos ? ` | objetos ${Object.entries(m.objetos).map(([type, o]) => `${type.replace("minecraft:", "")} ${o.soltados}/${o.recogidos}/${o.suelo}`).join(", ")} (soltados/recogidos/suelo)` : ""}${Object.keys(m.perdidos ?? {}).length ? ` | PERDIDOS ${JSON.stringify(m.perdidos)}` : ""}${variant.repone ? ` | vetas ${m.vetas.avisos} (${m.vetas.pctStone ?? "?"} % de la stone) | repuestos ${m.repuestos}` : ""}${valid ? "" : ` | DESCARTADA: ${m.motivos.join("; ")}`}`;
    } catch (error) {
      detail = `FALLÓ: ${(error as Error).message}`;
      discarded.push({ corrida: name, motivo: (error as Error).message });
      if (!channel.connected) throw error;
      channel.send({ type: "abort" });
    }
    console.log(`[${i}/${total}] ${name}: ${detail}`);
    await appendFile(join(session, "sesion.log"), `${name}: ${detail}\n`);
    if (!valid && attempt < 3) queue.push({ scenario, r, attempt: attempt + 1 });
    else if (!valid) failures++;
  }
  const table = [...results].map(([id, rates]) => aggregate(id, rates)).sort((a, b) => a.escenario.localeCompare(b.escenario));
  console.table(table);
  await writeFile(join(session, isPart ? `resultados-${part}.json` : "resultados.json"), JSON.stringify({ escenarios: table, bruto: Object.fromEntries(raw), descartadas: discarded }, null, 2));
} catch (error) {
  failures++;
  console.error(error);
  if (client) console.error(client.output().slice(-3_000));
} finally {
  channel.send({ type: "quit" });
  // El juego puede tardar más de 15 s en cerrarse, y hasta entonces no escribe el cierre del registro.
  if (client) await Promise.race([client.exit, sleep(60_000)]);
  // Solo al cerrar se sabe si el registro perdió eventos; en ese caso fallan los datos de toda la sesión.
  const end = parseProbe(await probe.read().catch(() => "")).findLast((e) => e.type === "end");
  if (end?.dropped !== 0 || end.failures !== 0) {
    failures++;
    console.error("El registro de mining-probe perdió eventos o no cerró bien", end);
  }
  channel.close();
  await Promise.all([server.stop(), network.stop()]);
}
process.exit(failures === 0 ? 0 : 1);
