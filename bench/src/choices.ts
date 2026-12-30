// Las elecciones de destino de docs/19: si convenía el elegido desde donde estaba. Sin lectura de archivos.
import type { ClientTick } from "./metrics.ts";
import type { Step } from "./profile.ts";

export type Point = readonly [number, number, number];
export type ChoiceKind = "pared" | "parche" | "punto" | "objeto" | "cofre";
export interface Choice { readonly of: ChoiceKind; readonly to: Point; readonly n: number; readonly all: readonly Point[] }

/** Distancia al centro del destino desde la que se da por llegado: la de picar o poner, salvo donde hay que pisar. */
const ARRIVE: Record<ChoiceKind, number> = { pared: 4.5, parche: 4.5, punto: 1, objeto: 1.5, cofre: 1 };
/** Ni el depósito ni el sitio desde el que actuar forman un recorrido que se pueda reordenar. */
const UNORDERED: ReadonlySet<ChoiceKind> = new Set<ChoiceKind>(["cofre", "punto"]);
const WORST = 10;

/** De la pared el mod anota casillas, que se miden al centro; de lo demás, el punto exacto. */
const center = (of: ChoiceKind, p: Point): Point => (of === "pared" || of === "parche" ? [p[0] + 0.5, p[1] + 0.5, p[2] + 0.5] : p);
const dist = (a: Point, b: Point): number => Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]);

export interface Made {
  readonly run: string;
  readonly worker: string;
  readonly of: ChoiceKind;
  readonly assignment: number | undefined;
  /** Segundos desde el primer tick de la corrida. */
  readonly second: number;
  readonly pos: Point;
  readonly to: Point;
  readonly nearest: Point;
  /** Bloques en línea recta de más frente al más cercano; 0 si era el más cercano o empataba. */
  readonly extra: number;
  readonly walked: number;
  readonly straight: number;
  readonly arrived: boolean;
}

/** Las elecciones de un worker, en orden, con lo caminado hasta llegar o hasta la siguiente del mismo tipo. */
export function choicesOf(run: string, worker: string, origin: number, steps: readonly Step[]): Made[] {
  const made: Made[] = [];
  for (const [i, { tick }] of steps.entries()) {
    const choice = tick.choice;
    if (!choice || !tick.pos) continue;
    const from = tick.pos, goal = center(choice.of, choice.to);
    let nearest = choice.to, best = dist(from, goal);
    const chosen = best;
    for (const candidate of choice.all) {
      const d = dist(from, center(choice.of, candidate));
      if (d < best - 1e-9) [nearest, best] = [candidate, d];
    }
    let walked = 0, end = from, arrived = chosen <= ARRIVE[choice.of];
    for (let j = i + 1; !arrived && j < steps.length; j++) {
      const next: ClientTick = steps[j]!.tick;
      // Tras un hueco no se sabe por dónde anduvo.
      if (steps[j]!.seconds === null) break;
      walked += steps[j]!.moved;
      end = next.pos ?? end;
      arrived = dist(end, goal) <= ARRIVE[choice.of];
      if (next.choice?.of === choice.of) break;
    }
    made.push({ run, worker, of: choice.of, assignment: tick.assignment, second: (tick.tNanos - origin) / 1e9, pos: from,
      to: choice.to, nearest, extra: chosen - best, walked, straight: dist(from, end), arrived });
  }
  return made;
}

const length = (start: Point, path: readonly Point[]): number => path.reduce((sum, p, i) => sum + dist(i ? path[i - 1]! : start, p), 0);

/** Recorrido abierto corto desde `start`: vecino más próximo mejorado con 2-opt. */
export function shortOrder(start: Point, points: readonly Point[]): Point[] {
  const left = [...points], path: Point[] = [];
  for (let at = start; left.length > 0;) {
    let best = 0;
    for (let i = 1; i < left.length; i++) if (dist(at, left[i]!) < dist(at, left[best]!)) best = i;
    at = left.splice(best, 1)[0]!;
    path.push(at);
  }
  for (let improved = true; improved;) {
    improved = false;
    for (let i = 0; i < path.length - 1; i++) {
      for (let j = i + 1; j < path.length; j++) {
        const before = i ? path[i - 1]! : start, after = path[j + 1];
        const gain = dist(before, path[i]!) - dist(before, path[j]!) + (after ? dist(path[j]!, after) - dist(path[i]!, after) : 0);
        if (gain <= 1e-9) continue;
        path.splice(i, j - i + 1, ...path.slice(i, j + 1).reverse());
        improved = true;
      }
    }
  }
  return path;
}

export interface Batch { readonly of: ChoiceKind; readonly points: number; readonly real: number; readonly short: number }

/** Una tanda son las elecciones seguidas de un tipo dentro de la misma asignación; recibe las de un solo worker. */
export function batchesOf(made: readonly Made[]): Batch[] {
  const batches: Batch[] = [];
  for (const of of new Set(made.map((m) => m.of))) {
    if (UNORDERED.has(of)) continue;
    const own = made.filter((m) => m.of === of);
    for (let first = 0, i = 1; i <= own.length; i++) {
      if (i < own.length && own[i]!.assignment === own[first]!.assignment) continue;
      const tanda = own.slice(first, i);
      first = i;
      const start = tanda[0]!.pos;
      const path = tanda.map((m) => center(m.of, m.to));
      // Volver a un destino ya elegido alarga el orden real, no el corto.
      const unique = [...new Map(path.map((p) => [p.join(), p])).values()];
      if (unique.length < 2) continue;
      batches.push({ of, points: unique.length, real: length(start, path),
        short: Math.min(length(start, shortOrder(start, unique)), length(start, unique)) });
    }
  }
  return batches;
}

export interface Elections {
  readonly types: readonly { readonly of: ChoiceKind; readonly count: number; readonly notNearestPercent: number;
    /** Media entre las que no fueron al más cercano. */
    readonly extraMean: number | null; readonly walkedMean: number; readonly straightMean: number; readonly arrived: number }[];
  readonly batches: readonly { readonly of: ChoiceKind; readonly batches: number; readonly points: number; readonly real: number; readonly short: number }[];
  readonly worst: readonly Made[];
}

export function elections(made: readonly Made[], batches: readonly Batch[]): Elections {
  const sum = <T>(list: readonly T[], value: (x: T) => number): number => list.reduce((n, x) => n + value(x), 0);
  const kinds = Object.keys(ARRIVE) as ChoiceKind[];
  return {
    types: kinds.flatMap((of) => {
      const own = made.filter((m) => m.of === of);
      if (own.length === 0) return [];
      const worse = own.filter((m) => m.extra > 1e-9);
      return [{ of, count: own.length, notNearestPercent: 100 * worse.length / own.length,
        extraMean: worse.length ? sum(worse, (m) => m.extra) / worse.length : null,
        walkedMean: sum(own, (m) => m.walked) / own.length, straightMean: sum(own, (m) => m.straight) / own.length,
        arrived: own.filter((m) => m.arrived).length }];
    }),
    batches: kinds.flatMap((of) => {
      const own = batches.filter((b) => b.of === of);
      return own.length === 0 ? [] : [{ of, batches: own.length, points: sum(own, (b) => b.points),
        real: sum(own, (b) => b.real), short: sum(own, (b) => b.short) }];
    }),
    worst: made.filter((m) => m.extra > 1e-9).sort((a, b) => b.extra - a.extra).slice(0, WORST),
  };
}
