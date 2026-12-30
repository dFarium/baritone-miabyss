/** La comprobación automática de docs/20-grabacion.md: seis invariantes que dicen si a una grabación le falta algo. */
import { readdir } from "node:fs/promises";
import { join } from "node:path";
import { inRegion, normalizeState, readLines, Replay, World, type Item, type Region, type Slots, type Triple } from "./recording.ts";
import { median } from "./stats.ts";

export const CHECKS = ["Mundo", "Vista del worker", "Inventarios y cofres", "Continuidad", "Decisiones", "Objetos"] as const;
type Check = (typeof CHECKS)[number];

export interface Report {
  readonly ok: boolean;
  readonly checks: readonly { readonly name: Check; readonly problems: number; readonly examples: readonly string[]; readonly notes: readonly string[] }[];
  /** Mediana de reloj del worker menos reloj del servidor en el mismo `gt`, en ms. */
  readonly clockOffsetMs: Readonly<Record<string, number>>;
}

const EXAMPLES = 4;
/** Lo enviado en los últimos ticks puede no estar confirmado todavía. */
const ACK_TICKS = 40;
/** Lo que puede tardar el cliente en ver un cambio del servidor. */
const SEEN_TICKS = 40;

class Findings {
  readonly #found = new Map<Check, { problems: number; examples: string[]; notes: string[] }>(
    CHECKS.map((name) => [name, { problems: 0, examples: [], notes: [] }]));

  add(check: Check, text: string): void {
    const found = this.#found.get(check)!;
    if (found.problems++ < EXAMPLES) found.examples.push(text);
  }

  note(check: Check, text: string): void {
    this.#found.get(check)!.notes.push(text);
  }

  report(clockOffsetMs: Record<string, number>): Report {
    const checks = [...this.#found].map(([name, found]) => ({ name, ...found }));
    return { ok: checks.every((c) => c.problems === 0), checks, clockOffsetMs };
  }
}

interface ServerChange { readonly gt: number; readonly state: string }

interface Server {
  readonly initial: World;
  /** Los cambios de cada casilla, en orden. */
  readonly changes: Map<string, ServerChange[]>;
  readonly end: World;
  /** El `ms` de cada `gt`. */
  readonly clock: Map<number, number>;
  readonly inventories: Map<string, Slots>;
}

/** El `gt` de cada `t`, según las líneas periódicas. */
async function gameTimes(path: string, k: "t" | "tick"): Promise<(t: number) => number> {
  const known = new Map<number, number>();
  let last = 0;
  for await (const line of readLines(path)) {
    if (line.k === k && typeof line.gt === "number") known.set(line.t, last = line.gt);
  }
  return (t) => known.get(t) ?? known.get(t + 1) ?? known.get(t - 1) ?? last;
}

const show = (p: Triple): string => p.join(",");

/** Un servidor reiniciado deja dos grabaciones: cada una se comprueba sola y luego se suman. */
async function checkServer(path: string, name: string, server: Server, found: Findings): Promise<void> {
  const gt = await gameTimes(path, "tick");
  const state = new Replay();
  const finals: Region[] = [];
  const finalContainers = new Map<string, string>();
  const objects = new Map<number, string>();
  let tick: number | null = null;
  for await (const line of readLines(path)) {
    if (line.k === "region" && line.fase === "fin") {
      finals.push(line as unknown as Region);
      continue;
    }
    if (line.k === "region") server.initial.region(line as unknown as Region);
    if (line.k === "cont" && line.fase === "fin") finalContainers.set(String(line.p), JSON.stringify(line.items));
    else state.apply(line);
    if (line.k === "b") {
      const key = String(line.p);
      let list = server.changes.get(key);
      if (!list) server.changes.set(key, list = []);
      list.push({ gt: gt(line.t), state: normalizeState(line.a as string) });
    } else if (line.k === "tick") {
      if (tick !== null && line.t !== tick + 1) found.add("Continuidad", `${name}: faltan los ticks ${tick + 1} a ${line.t - 1}`);
      tick = line.t;
      server.clock.set(line.gt as number, line.ms as number);
    } else if (line.k === "perdidos") found.add("Continuidad", `${name}: ${line.n as number} líneas perdidas`);
    else if (line.k === "o+") objects.set(line.id as number, `${line.objeto as string} id ${line.id as number} del tick ${line.t}`);
    else if (line.k === "o-" || (line.k === "o" && line.fin === "en-el-suelo")) objects.delete(line.id as number);
    else if (line.k === "inv" && (line.fase === "fin" || line.fase === "sale")) {
      server.inventories.set(line.jug as string, new Map(state.inventories.get(line.jug as string)));
    }
  }
  if (finals.length === 0) found.add("Mundo", `${name}: no tiene la región final`);
  const end = new World();
  for (const region of finals) {
    end.region(region);
    server.end.region(region);
  }
  for (const [p, block] of end.blocks()) {
    const expected = state.world.get(p);
    if (expected !== block) found.add("Mundo", `${name} ${show(p)}: inicial más cambios da ${expected ?? "nada"} y al final hay ${block}`);
  }
  for (const [p, items] of finalContainers) {
    const slots = state.containers.get(p);
    const rebuilt = JSON.stringify([...slots ?? []].sort(([a], [b]) => a - b));
    const actual = JSON.stringify([...(JSON.parse(items) as ({ casilla: number } & Item)[])].map(({ casilla, ...item }) => [casilla, item]));
    if (rebuilt !== actual) found.add("Inventarios y cofres", `${name}: el cofre ${p} no coincide con sus cambios`);
  }
  for (const object of objects.values()) found.add("Objetos", `${name}: ${object} no se recoge, ni se fusiona, ni se pierde, ni queda en el suelo`);
}

type Score = readonly number[];
const lower = (a: Score, b: Score): boolean => {
  for (let i = 0; i < Math.min(a.length, b.length); i++) if (Math.abs(a[i]! - b[i]!) > 1e-9) return a[i]! < b[i]!;
  return false;
};

interface Candidate { readonly s?: Score; readonly x?: string }

/** El elegido está entre los candidatos y es el de menor puntaje entre los no descartados; si no, falta algo. */
export function decisionProblem(line: object): string | null {
  const decision = line as { readonly cand?: readonly Candidate[]; readonly a?: number | null; readonly motivo?: string | null };
  const candidates = decision.cand ?? [];
  if (decision.a === null || decision.a === undefined) return decision.motivo ? null : "no eligió y no dice por qué";
  const chosen = candidates[decision.a];
  if (!chosen) return `el elegido (${decision.a}) no está entre los ${candidates.length} candidatos`;
  if (chosen.x !== undefined) return `el elegido está descartado (${chosen.x})`;
  if (!chosen.s) return candidates.filter((c) => c.x === undefined).length > 1 ? "el elegido no tiene puntaje" : null;
  const better = candidates.findIndex((c) => c.x === undefined && c.s !== undefined && lower(c.s, chosen.s!));
  return better < 0 ? null : `el candidato ${better} puntúa menos (${candidates[better]!.s!.join("/")}) que el elegido (${chosen.s.join("/")})`;
}

interface Box { readonly min: Triple; readonly max: Triple }

async function checkWorker(path: string, name: string, worker: string, server: Server | null, found: Findings,
  offsets: Record<string, number>): Promise<void> {
  const gt = await gameTimes(path, "t");
  const state = new Replay();
  const decisions = new Map<number, string>();
  const unacked = new Map<number, number>();
  const clock: number[] = [];
  /** De las casillas que el servidor cambió, qué fue viendo el worker y cuándo. */
  const seen = new Map<string, ServerChange[]>();
  /** Las zonas que el mod dice estar mirando, desde qué `gt` (líneas `zonas`, si las escribe). */
  const zones: { readonly gt: number; readonly group: string; readonly boxes: readonly Box[] }[] = [];
  let tick: number | null = null, lastTick = 0, lastGt = 0;

  const saw = (p: Triple, at: number) => {
    const block = state.world.get(p);
    if (block === undefined) return;
    let list = seen.get(String(p));
    if (!list) seen.set(String(p), list = []);
    list.push({ gt: at, state: block });
  };

  for await (const line of readLines(path)) {
    state.apply(line);
    lastTick = Math.max(lastTick, line.t);
    switch (line.k) {
      case "t": {
        if (tick !== null && line.t !== tick + 1) found.add("Continuidad", `${name}: faltan los ticks ${tick + 1} a ${line.t - 1}`);
        tick = line.t;
        lastGt = line.gt as number;
        const ms = server?.clock.get(line.gt as number);
        if (ms !== undefined) clock.push((line.ms as number) - ms);
        break;
      }
      case "b": if (server?.changes.has(String(line.p))) saw(line.p as Triple, gt(line.t)); break;
      case "region":
        for (const key of server?.changes.keys() ?? []) {
          const p = key.split(",").map(Number) as unknown as Triple;
          if (inRegion(line as unknown as Region, p)) saw(p, gt(line.t));
        }
        break;
      case "zonas": zones.push({ gt: gt(line.t), group: String(line.grupo),
        boxes: (line.cajas as number[][]).map((b) => ({ min: [b[0]!, b[1]!, b[2]!], max: [b[3]!, b[4]!, b[5]!] })) }); break;
      case "perdidos": found.add("Continuidad", `${name}: ${line.n as number} líneas perdidas`); break;
      case "a": if (typeof line.seq === "number") unacked.set(line.seq, line.t); break;
      case "ack": for (const seq of unacked.keys()) if (seq <= (line.seq as number)) unacked.delete(seq); break;
      case "d": {
        decisions.set(line.id as number, `${line.of as string} ${line.id as number} del tick ${line.t}`);
        const problem = decisionProblem(line);
        if (problem) found.add("Decisiones", `${name}: ${line.of as string} ${line.id as number} (tick ${line.t}): ${problem}`);
        break;
      }
      case "df": decisions.delete(line.id as number); break;
    }
  }

  for (const [seq, at] of unacked) {
    if (lastTick - at > ACK_TICKS) found.add("Continuidad", `${name}: la acción ${seq} del tick ${at} no tiene confirmación`);
  }
  for (const decision of decisions.values()) found.add("Decisiones", `${name}: ${decision} no tiene \`df\``);
  if (clock.length) offsets[worker] = median(clock);
  if (!server) return;

  // Lo que nadie cambió tiene que ser como al empezar; lo cambiado, algún valor que de verdad tuvo.
  let stale = 0;
  for (const [p, block] of state.world.blocks()) {
    const real = server.initial.get(p);
    if (real === undefined) continue;
    const changes = server.changes.get(String(p));
    if (!changes) {
      if (block !== real) found.add("Vista del worker", `${name} ${show(p)}: ve ${block} y el servidor nunca dejó de tener ${real}`);
    } else if (block !== changes.at(-1)!.state) {
      if (block !== real && !changes.some((c) => c.state === block)) {
        found.add("Vista del worker", `${name} ${show(p)}: ve ${block}, que el servidor nunca tuvo ahí`);
      } else stale++;
    }
  }
  if (zones.length === 0) {
    if (stale) found.note("Vista del worker", `${name}: ${stale} casillas quedaron con un valor anterior (sin líneas \`zonas\` no se sabe si ya no las miraba)`);
  } else {
    /** Si desde `from` hasta `to` no dejó de mirar esa casilla. */
    const watched = (p: Triple, from: number, to: number): boolean => {
      const groups = new Map<string, readonly Box[]>();
      const covers = () => [...groups.values()].some((boxes) => boxes.some((box) => inRegion(box, p)));
      let at = 0;
      for (; at < zones.length && zones[at]!.gt <= from; at++) groups.set(zones[at]!.group, zones[at]!.boxes);
      if (!covers()) return false;
      for (; at < zones.length && zones[at]!.gt <= to; at++) {
        groups.set(zones[at]!.group, zones[at]!.boxes);
        if (!covers()) return false;
      }
      return true;
    };
    for (const [key, changes] of server.changes) {
      const p = key.split(",").map(Number) as unknown as Triple;
      for (const [i, change] of changes.entries()) {
        const until = change.gt + SEEN_TICKS;
        if (until > lastGt || !watched(p, change.gt, until)) continue;
        const known = (seen.get(key) ?? []).findLast((s) => s.gt <= until)?.state ?? state.world.get(p);
        if (known !== undefined && !changes.slice(i).some((c) => c.state === known) ) {
          found.add("Vista del worker", `${name} ${key}: el servidor puso ${change.state} en gt ${change.gt} y no lo vio`);
        }
      }
    }
  }

  const real = server.inventories.get(worker);
  const own = state.inventories.get("") ?? new Map<number, Item>();
  if (!real) {
    found.add("Inventarios y cofres", `${name}: el servidor no tiene el inventario final de ${worker}`);
    return;
  }
  const text = (item: Item | undefined) => (item ? `${item.n} ${item.objeto}${item.durabilidad === undefined ? "" : ` (${item.durabilidad})`}` : "vacía");
  for (const slot of new Set([...real.keys(), ...own.keys()])) {
    if (text(real.get(slot)) !== text(own.get(slot))) {
      found.add("Inventarios y cofres", `${name} casilla ${slot}: según el worker ${text(own.get(slot))}; según el servidor ${text(real.get(slot))}`);
    }
  }
}

const RECORDING = /^grabacion-(?!servidor)(.+?)(-\d+)?\.jsonl(\.gz)?$/;
const SERVER = /^grabacion-servidor(-\d+)?\.jsonl(\.gz)?$/;

/** Comprueba la carpeta de una corrida. */
export async function checkRecording(dir: string): Promise<Report> {
  const files = (await readdir(dir)).sort();
  const found = new Findings();
  const offsets: Record<string, number> = {};
  let server: Server | null = null;
  for (const file of files.filter((f) => SERVER.test(f))) {
    server ??= { initial: new World(), changes: new Map(), end: new World(), clock: new Map(), inventories: new Map() };
    await checkServer(join(dir, file), file, server, found);
  }
  if (!server) {
    for (const check of ["Mundo", "Vista del worker", "Inventarios y cofres", "Objetos"] as const) found.add(check, "falta grabacion-servidor.jsonl");
  }

  const workers = files.filter((f) => RECORDING.test(f));
  // Cada worker que dejó ticks tiene que haber dejado grabación.
  const expected = new Set(files.flatMap((f) => /^client-ticks-(.+?)(-\d+)?\.jsonl$/.exec(f)?.[1] ?? []));
  for (const worker of expected) {
    if (!workers.some((f) => RECORDING.exec(f)![1] === worker)) found.add("Continuidad", `falta grabacion-${worker}.jsonl`);
  }
  if (workers.length === 0) {
    for (const check of ["Vista del worker", "Decisiones"] as const) found.add(check, "no hay ninguna grabación de worker");
  }
  for (const file of workers) await checkWorker(join(dir, file), file, RECORDING.exec(file)![1]!, server, found, offsets);

  const dispatch = files.find((f) => /^reparto\.jsonl(\.gz)?$/.test(f));
  if (!dispatch) found.add("Decisiones", "falta reparto.jsonl");
  else {
    for await (const line of readLines(join(dir, dispatch))) {
      for (const decision of (line.decisiones ?? []) as { worker: number }[]) {
        const problem = decisionProblem(decision);
        if (problem) found.add("Decisiones", `reparto ${line.t}, worker ${decision.worker}: ${problem}`);
      }
    }
  }
  return found.report(offsets);
}

export function describe(report: Report): string {
  return [
    `Grabación ${report.ok ? "completa" : "INCOMPLETA"}`,
    ...report.checks.flatMap((c, i) => [
      `${i + 1}. ${c.name}: ${c.problems === 0 ? "bien" : `${c.problems} fallo(s)`}`,
      ...c.examples.map((e) => `   - ${e}`),
      ...c.notes.map((n) => `   (${n})`),
    ]),
  ].join("\n");
}
