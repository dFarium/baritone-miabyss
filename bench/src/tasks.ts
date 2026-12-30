// Cuánto cuesta cada tarea (docs/19-traza.md): si lo que se saca compensa el tiempo. Sin lectura de archivos.
import type { ServerEvent } from "./metrics.ts";
import type { Step } from "./profile.ts";
import { ORES } from "./walls.ts";

export const KINDS = ["pared", "objetos", "depósito", "mochila", "repaso", "excavar"] as const;
export type TaskKind = (typeof KINDS)[number];

/** Dos tramos de la misma tarea separados por menos que esto son uno. */
const JOIN_SECONDS = 1;
/** Con esto el viaje al depósito ha terminado aunque no hubiera `mueve-vuelta`. */
const BACK_TO_WORK = /^(mina-|pared-|repaso-|mueve-sector|mueve-carril|mueve-baja|espera-sector)/;
const WORST = 10;

export interface Task {
  readonly run: string;
  readonly worker: string;
  readonly kind: TaskKind;
  /** Segundos desde el primer tick de la corrida, al empezar. */
  readonly second: number;
  readonly pos: readonly [number, number, number] | null;
  readonly seconds: number;
  readonly walking: number;
  readonly acting: number;
  readonly idle: number;
  /** null si la tarea no tiene unidades o faltan los eventos para contarlas. */
  readonly units: number | null;
}

/** Lo que hace falta para medir el bloque de piedra y el mineral de dentro del sector. */
export interface Rates { stoneSeconds: number; stoneBlocks: number; oreSeconds: number; oreBlocks: number }

const isOre = (e: ServerEvent): boolean => e.state !== undefined && ORES.has(e.state);

/** A qué tarea pertenece cada tick: a una sola, para no contar el mismo segundo dos veces. */
function label(steps: readonly Step[]): (TaskKind | null)[] {
  const kinds: (TaskKind | null)[] = steps.map(() => null);
  const state = (i: number): string => steps[i]!.tick.do ?? "";
  let trip = false, returning = false;
  for (let i = 0; i < steps.length; i++) {
    const s = state(i);
    if (trip && ((returning && s !== "mueve-vuelta") || BACK_TO_WORK.test(s))) trip = false;
    if (!trip && (s === "mueve-deposito" || s === "mueve-cofres" || (s.startsWith("depo-") && s !== "depo-mochila"))) {
      trip = true;
      returning = false;
    }
    if (!trip) continue;
    kinds[i] = "depósito";
    if (s === "mueve-vuelta") returning = true;
  }
  const walls = new Map<number, [number, number]>();
  steps.forEach(({ tick }, i) => {
    if (tick.assignment === undefined || !tick.do?.startsWith("pared-")) return;
    const span = walls.get(tick.assignment);
    if (span) span[1] = i;
    else walls.set(tick.assignment, [i, i]);
  });
  for (const [assignment, [from, to]] of walls) {
    for (let i = from; i <= to; i++) if (kinds[i] === null && steps[i]!.tick.assignment === assignment) kinds[i] = "pared";
  }
  steps.forEach((_, i) => {
    const s = state(i);
    if (kinds[i] === null) kinds[i] = s.startsWith("objeto-") ? "objetos" : s.startsWith("repaso-") ? "repaso" : s === "depo-mochila" ? "mochila" : null;
  });
  for (const kind of ["depósito", "mochila", "objetos", "repaso"] as const) {
    let last = -1;
    for (let i = 0; i < steps.length; i++) {
      if (kinds[i] !== kind) continue;
      const between = steps.slice(last + 1, i);
      if (last >= 0 && between.length > 0 && steps[i]!.tick.assignment === steps[last]!.tick.assignment
        && between.every((b, j) => b.seconds !== null && kinds[last + 1 + j] !== "depósito" && kinds[last + 1 + j] !== "pared")
        && between.reduce((n, b) => n + b.seconds!, 0) < JOIN_SECONDS) kinds.fill(kind, last + 1, i);
      last = i;
    }
  }
  // Excavar es lo que queda con sector asignado.
  return kinds.map((kind, i) => (kind ?? (steps[i]!.tick.do !== undefined && steps[i]!.tick.assignment !== undefined ? "excavar" : null)));
}

type Open = { -readonly [K in keyof Task]: Task[K] };

/** Las tareas de un worker; acumula en `rates` lo que sirve de vara de medir. */
export function tasksOf(run: string, worker: string, origin: number, steps: readonly Step[], events: readonly ServerEvent[] | null, rates: Rates): Task[] {
  const kinds = label(steps);
  const tasks: Open[] = [];
  const of: (Open | null)[] = steps.map(() => null);
  const walls = new Map<number, Open>();
  let current: Open | null = null, assignment: number | undefined;
  steps.forEach((step, i) => {
    const kind = kinds[i];
    const { tick } = step;
    // Tras un hueco no se sabe si seguía en lo mismo.
    if (step.seconds === null || !kind) {
      current = null;
      return;
    }
    // La pared es una por sector aunque un viaje la parta; el viaje sigue aunque cambie el sector.
    const wall = kind === "pared" ? walls.get(tick.assignment!) : undefined;
    if (wall) current = wall;
    else if (kind === "pared" || current?.kind !== kind || (kind !== "depósito" && tick.assignment !== assignment)) {
      current = { run, worker, kind, second: (tick.tNanos - origin) / 1e9 - step.seconds, pos: tick.pos ?? null,
        seconds: 0, walking: 0, acting: 0, idle: 0, units: kind === "repaso" || events === null ? null : 0 };
      tasks.push(current);
      if (kind === "pared") walls.set(tick.assignment!, current);
    }
    assignment = tick.assignment;
    of[i] = current;
    const s = tick.do!;
    const acting = tick.destroying || s === "mina-piedra" || s === "mina-mineral" || s === "pared-mina" || s === "pared-parcha"
      || (s.startsWith("depo-") && s !== "depo-cola");
    current.seconds += step.seconds;
    current[acting ? "acting" : tick.walk ? "walking" : "idle"] += step.seconds;
    if (s === "mina-piedra") rates.stoneSeconds += step.seconds;
    if (s === "mina-mineral") rates.oreSeconds += step.seconds;
    if (current.units === null) return;
    // Los montones los anota el propio cliente, no el servidor.
    if (kind === "depósito") current.units += (tick.deposit?.stacks ?? 0) + (tick.deposit?.packed ?? 0);
    if (kind === "mochila") current.units += tick.deposit?.packed ?? 0;
  });

  for (const e of events ?? []) {
    if (e.player !== worker || e.tNanos === undefined || e.cancelled) continue;
    // El tick que termina justo después del evento es el que lo contiene.
    let low = 0, high = steps.length;
    while (low < high) {
      const mid = (low + high) >> 1;
      if (steps[mid]!.tick.tNanos < e.tNanos) low = mid + 1;
      else high = mid;
    }
    if (low === steps.length || e.tNanos <= steps[0]!.tick.tNanos - (steps[0]!.seconds ?? 0) * 1e9) continue;
    const task = of[low];
    if (e.type === "break") {
      if (!isOre(e)) rates.stoneBlocks++;
      else if (kinds[low] !== "pared") rates.oreBlocks++;
    }
    if (!task || task.units === null) continue;
    if (task.kind === "pared" && ((e.type === "break" && isOre(e)) || e.type === "place")) task.units++;
    else if (task.kind === "excavar" && e.type === "break") task.units++;
    else if (task.kind === "objetos" && e.type === "pickup") task.units += e.amount ?? 1;
  }
  return tasks;
}

export interface TaskSummary {
  readonly kind: TaskKind;
  readonly count: number;
  readonly mean: number;
  readonly median: number;
  readonly max: number;
  readonly units: number | null;
  /** Solo con las tareas que sacaron algo. */
  readonly perUnit: number | null;
  readonly wasted: { readonly count: number; readonly seconds: number } | null;
  readonly walkingPercent: number;
  readonly actingPercent: number;
  readonly idlePercent: number;
  /** Bloques de piedra que se picarían en el tiempo de una tarea media y en el de una unidad. */
  readonly stonePerTask: number | null;
  readonly stonePerUnit: number | null;
}

export interface Tasks {
  readonly summary: readonly TaskSummary[];
  readonly secondsPerStone: number | null;
  readonly secondsPerOre: number | null;
  readonly worst: readonly Task[];
}

export function summarize(tasks: readonly Task[], rates: Rates): Tasks {
  const sum = (list: readonly Task[], value: (t: Task) => number): number => list.reduce((n, t) => n + value(t), 0);
  const secondsPerStone = rates.stoneBlocks && rates.stoneSeconds ? rates.stoneSeconds / rates.stoneBlocks : null;
  const stones = (seconds: number | null): number | null => (seconds === null || secondsPerStone === null ? null : seconds / secondsPerStone);
  const cost = (t: Task): number => (t.units ? t.seconds / t.units : t.seconds);
  const worst: Task[] = [];
  const summary = KINDS.flatMap((kind): TaskSummary[] => {
    const own = tasks.filter((t) => t.kind === kind);
    if (own.length === 0) return [];
    const sorted = own.map((t) => t.seconds).sort((a, b) => a - b);
    const total = sum(own, (t) => t.seconds);
    const counted = own.every((t) => t.units !== null);
    const useful = own.filter((t) => t.units !== null && t.units > 0);
    const wasted = own.filter((t) => t.units === 0);
    const perUnit = useful.length ? sum(useful, (t) => t.seconds) / sum(useful, (t) => t.units!) : null;
    // Sin unidades que repartir (repaso) la más cara es la más larga.
    worst.push(...(kind === "repaso" ? [...own] : useful).sort((a, b) => cost(b) - cost(a)).slice(0, WORST));
    return [{
      kind, count: own.length, mean: total / own.length,
      median: (sorted[(sorted.length - 1) >> 1]! + sorted[sorted.length >> 1]!) / 2,
      max: sorted.at(-1)!,
      units: counted ? sum(own, (t) => t.units!) : null,
      perUnit,
      wasted: counted ? { count: wasted.length, seconds: sum(wasted, (t) => t.seconds) } : null,
      walkingPercent: total ? 100 * sum(own, (t) => t.walking) / total : 0,
      actingPercent: total ? 100 * sum(own, (t) => t.acting) / total : 0,
      idlePercent: total ? 100 * sum(own, (t) => t.idle) / total : 0,
      stonePerTask: stones(total / own.length),
      stonePerUnit: stones(perUnit),
    }];
  });
  return { summary, secondsPerStone, secondsPerOre: rates.oreBlocks && rates.oreSeconds ? rates.oreSeconds / rates.oreBlocks : null, worst };
}
