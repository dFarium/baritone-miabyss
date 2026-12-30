// En qué se le va el tiempo al worker, a partir de la traza de docs/19-traza.md. Sin lectura de archivos.
import { batchesOf, choicesOf, elections, type Batch, type Elections, type Made } from "./choices.ts";
import type { ClientTick, ServerEvent } from "./metrics.ts";
import type { AssignmentRow } from "./orchestrated.ts";
import { summarize, tasksOf, type Rates, type Task, type Tasks } from "./tasks.ts";

export const GROUPS = {
  "Minar": ["mina-piedra", "mina-mineral", "mina-servidor", "mina-ritmo", "mina-busca"],
  "Moverse": ["mueve-carril", "mueve-baja", "mueve-sector", "mueve-vuelta", "mueve-deposito", "mueve-cofres", "mueve-cuarto"],
  "Objetos": ["objeto-camino", "objeto-espera", "objeto-final-camino", "objeto-final-espera"],
  "Paredes": ["pared-busca", "pared-camino", "pared-mina", "pared-parcha", "pared-recoge", "pared-espera"],
  "Depósito": ["depo-cofre", "depo-mesa", "depo-lava", "depo-mochila", "depo-picos", "depo-comida", "depo-pociones", "depo-cola"],
  "Consumir": ["come", "bebe"],
  "Repaso": ["repaso-camino", "repaso-mira"],
  "Espera": ["espera-sector", "espera-cuarto", "espera-otro"],
  "Sin clasificar": ["otro"],
} as const;

/** Grupo de las corridas sin `do`: su `activity` no se traduce a estados que no registró. */
export const NO_DETAIL = "sin detalle";

const GROUP_OF = new Map<string, string>(Object.entries(GROUPS).flatMap(([group, states]) => states.map((s) => [s, group] as const)));

/** Un salto mayor es un cliente parado o reiniciado, no tiempo de ningún estado. */
const GAP_SECONDS = 1;
/** En un tick no se anda tanto: es un teletransporte (muerte, reaparición). */
const TELEPORT_BLOCKS = 8;
const LONGEST = 10;

export interface RunInput {
  readonly name: string;
  readonly workers: readonly { readonly name: string; readonly ticks: readonly ClientTick[] }[];
  readonly assignments: readonly AssignmentRow[] | null;
  readonly events: readonly ServerEvent[] | null;
}

/** Un tick dentro de la ventana; `seconds` es null si fue un hueco. */
export interface Step { readonly tick: ClientTick; readonly seconds: number | null; readonly moved: number; readonly gap?: number }

/** Del primer al último tick con asignación; cada uno dura lo que pasó desde el anterior, esté o no en la ventana. */
export function windowSteps(ticks: readonly ClientTick[]): Step[] {
  const first = ticks.findIndex((t) => t.assignment !== undefined);
  if (first < 0) return [];
  const last = ticks.findLastIndex((t) => t.assignment !== undefined);
  return ticks.slice(first, last + 1).map((tick, i) => {
    const before = ticks[first + i - 1];
    const seconds = before === undefined ? 0 : (tick.tNanos - before.tNanos) / 1e9;
    if (seconds > GAP_SECONDS) return { tick, seconds: null, moved: 0, gap: seconds };
    const moved = before?.pos && tick.pos ? Math.hypot(...tick.pos.map((v, a) => v - before.pos![a]!)) : 0;
    return { tick, seconds, moved: moved > TELEPORT_BLOCKS ? 0 : moved };
  });
}

interface StateSum { seconds: number; walk: number; still: number; distance: number; samples: number; reach: number; stillSamples: number; stillReach: number }

export interface Stretch { readonly run: string; readonly worker: string; readonly state: string; readonly start: number; readonly seconds: number;
  readonly pos: readonly [number, number, number] | null }

interface WorkerProfile {
  readonly run: string;
  readonly worker: string;
  readonly seconds: number;
  readonly waiting: number;
  readonly gapSeconds: number;
  readonly gaps: number;
  readonly sectors: number | null;
  readonly blocks: number | null;
  readonly states: ReadonlyMap<string, StateSum>;
}

/** Media de los workers que tienen el dato, con sus extremos; null si ninguno lo tiene. */
export interface Spread { readonly mean: number; readonly min: number; readonly max: number }

export function across(values: readonly (number | null)[]): Spread | null {
  const known = values.filter((v): v is number => v !== null);
  if (known.length === 0) return null;
  return { mean: known.reduce((a, b) => a + b, 0) / known.length, min: Math.min(...known), max: Math.max(...known) };
}

export interface Row {
  readonly group: string;
  /** null en la fila que suma el grupo. */
  readonly state: string | null;
  readonly seconds: Spread;
  readonly percent: number;
  /** null en las esperas. */
  readonly percentNoWait: number | null;
  readonly perSector: number | null;
  readonly per1000: number | null;
}

export interface Profile {
  readonly runs: readonly string[];
  readonly warnings: readonly string[];
  readonly workers: readonly { readonly run: string; readonly worker: string; readonly seconds: number; readonly gapSeconds: number;
    readonly gaps: number; readonly sectors: number | null; readonly blocks: number | null }[];
  readonly rows: readonly Row[];
  /** Si algún tick trae `walk`; sin él no hay viaje aprovechable ni minado caminando. */
  readonly walkKnown: boolean;
  readonly travel: readonly { readonly state: string; readonly seconds: number; readonly samples: number; readonly reachPercent: number | null }[];
  /** Parado y con muestras de `reach`: lo que se podría picar sin moverse. */
  readonly standing: readonly { readonly state: string; readonly seconds: number; readonly samples: number; readonly reachPercent: number }[];
  readonly elections: Elections;
  readonly tasks: Tasks;
  readonly mining: readonly { readonly state: string; readonly walking: number; readonly still: number }[];
  readonly distance: readonly { readonly state: string; readonly blocks: number }[];
  readonly longest: readonly Stretch[];
  readonly blocksPerSecond: number | null;
  readonly priorities: readonly { readonly state: string; readonly seconds: number; readonly perSector: number | null;
    readonly ceiling: number | null }[];
}

export function profile(runs: readonly RunInput[]): Profile {
  const warnings: string[] = [];
  const workers: WorkerProfile[] = [];
  const stretches: Stretch[] = [];
  const made: Made[] = [];
  const batches: Batch[] = [];
  const tasks: Task[] = [];
  const rates: Rates = { stoneSeconds: 0, stoneBlocks: 0, oreSeconds: 0, oreBlocks: 0 };
  const groupOf = new Map<string, string>();
  const unknown = new Map<string, number>();
  let walkKnown = false, reachTrue = false, reachFalse = false, oldTicks = 0;

  for (const run of runs) {
    if (run.assignments === null) warnings.push(`${run.name}: falta assignments.json; sin segundos por sector`);
    if (run.events === null) warnings.push(`${run.name}: falta server-events.jsonl; sin segundos por 1.000 bloques ni ritmo`);
    // Origen común para que los segundos de inicio se puedan cruzar entre workers.
    const origin = Math.min(...run.workers.flatMap((w) => (w.ticks.length > 0 ? [w.ticks[0]!.tNanos] : [])));
    for (const { name, ticks } of run.workers) {
      const steps = windowSteps(ticks);
      if (steps.length === 0) {
        warnings.push(`${run.name}: ${name} no tiene ningún tick con asignación; no cuenta`);
        continue;
      }
      const own = choicesOf(run.name, name, origin, steps);
      made.push(...own);
      batches.push(...batchesOf(own));
      tasks.push(...tasksOf(run.name, name, origin, steps, run.events, rates));
      const states = new Map<string, StateSum>();
      let seconds = 0, waiting = 0, gapSeconds = 0, gaps = 0;
      let open = null as { state: string; start: number; seconds: number; pos: Stretch["pos"] } | null;
      const close = (): void => {
        if (open) stretches.push({ run: run.name, worker: name, ...open });
        open = null;
      };
      for (const step of steps) {
        const { tick } = step;
        if (step.seconds === null) {
          close();
          gaps++;
          gapSeconds += step.gap!;
          continue;
        }
        let state = tick.do ?? tick.activity;
        let group = NO_DETAIL;
        if (tick.do === undefined) oldTicks++;
        else {
          if (!GROUP_OF.has(state)) {
            unknown.set(state, (unknown.get(state) ?? 0) + 1);
            state = "otro";
          }
          group = GROUP_OF.get(state)!;
        }
        groupOf.set(state, group);
        let sum = states.get(state);
        if (!sum) states.set(state, sum = { seconds: 0, walk: 0, still: 0, distance: 0, samples: 0, reach: 0, stillSamples: 0, stillReach: 0 });
        sum.seconds += step.seconds;
        sum.distance += step.moved;
        seconds += step.seconds;
        if (group === "Espera") waiting += step.seconds;
        if (tick.walk) {
          walkKnown = true;
          sum.walk += step.seconds;
          if (tick.reach !== undefined) {
            sum.samples++;
            if (tick.reach) sum.reach++;
          }
        } else {
          sum.still += step.seconds;
          if (tick.reach !== undefined) {
            sum.stillSamples++;
            if (tick.reach) sum.stillReach++;
          }
        }
        if (tick.reach === true) reachTrue = true;
        if (tick.reach === false) reachFalse = true;
        if (open?.state !== state) {
          close();
          open = { state, start: (tick.tNanos - origin) / 1e9 - step.seconds, seconds: 0, pos: tick.pos ?? null };
        }
        open!.seconds += step.seconds;
      }
      close();

      const from = steps[0]!.tick.tNanos, to = steps.at(-1)!.tick.tNanos;
      const sectors = run.assignments && new Set(run.assignments
        .filter((a) => a.worker === name && a.kind === "mine" && a.end === "completed")
        .map((a) => `${a.layer}:${a.ix},${a.iz}`)).size;
      const blocks = run.events && run.events.filter((e) => e.type === "break" && e.player === name && !e.cancelled
        && e.tNanos !== undefined && e.tNanos >= from && e.tNanos <= to).length;
      if (sectors === 0) warnings.push(`${run.name}: ${name} no excavó ningún sector entero; no entra en los segundos por sector`);
      workers.push({ run: run.name, worker: name, seconds, waiting, gapSeconds, gaps, sectors, blocks, states });
    }
  }

  for (const [state, n] of unknown) warnings.push(`estado desconocido \`${state}\` en ${n} ticks: cuenta como \`otro\``);
  if (oldTicks > 0) {
    warnings.push(`${oldTicks} ticks sin \`do\` (corrida antigua): se usa \`activity\` en el grupo «${NO_DETAIL}»; ahí las esperas no se separan `
      + "y solo `pica` cuenta como minar en las prioridades");
  }
  if (reachTrue && !reachFalse) warnings.push("`reach` solo aparece como true: si el mod omite los false, su porcentaje no vale");

  const order = Object.values(GROUPS).flat() as string[];
  const states = [...groupOf.keys()].sort((a, b) => (order.indexOf(a) + 1 || Infinity) - (order.indexOf(b) + 1 || Infinity) || a.localeCompare(b));
  const secondsIn = (w: WorkerProfile, list: readonly string[]): number => list.reduce((n, s) => n + (w.states.get(s)?.seconds ?? 0), 0);
  const mean = (value: (w: WorkerProfile) => number | null): number | null => across(workers.map(value))?.mean ?? null;
  const row = (group: string, state: string | null, list: readonly string[]): Row => ({
    group, state,
    seconds: across(workers.map((w) => secondsIn(w, list)))!,
    percent: mean((w) => (w.seconds > 0 ? 100 * secondsIn(w, list) / w.seconds : null)) ?? 0,
    percentNoWait: group === "Espera" ? null : mean((w) => (w.seconds > w.waiting ? 100 * secondsIn(w, list) / (w.seconds - w.waiting) : null)),
    perSector: mean((w) => (w.sectors ? secondsIn(w, list) / w.sectors : null)),
    per1000: mean((w) => (w.blocks ? 1000 * secondsIn(w, list) / w.blocks : null)),
  });
  const rows = workers.length === 0 ? [] : [...Object.keys(GROUPS), NO_DETAIL].flatMap((group) => {
    const own = states.filter((s) => groupOf.get(s) === group);
    return own.length === 0 ? [] : [row(group, null, own), ...own.map((s) => row(group, s, [s]))];
  });

  const perWorker = (state: string, value: (s: StateSum) => number): number => mean((w) => {
    const sum = w.states.get(state);
    return sum ? value(sum) : 0;
  }) ?? 0;
  const total = (state: string, value: (s: StateSum) => number): number =>
    workers.reduce((n, w) => n + (w.states.has(state) ? value(w.states.get(state)!) : 0), 0);
  // `mina-pausa` es tiempo muerto entre bloques: también se puede mejorar.
  const isMining = (state: string): boolean => state === "mina-piedra" || state === "mina-mineral" || (groupOf.get(state) === NO_DETAIL && state === "pica");

  return {
    runs: runs.map((r) => r.name),
    warnings,
    workers: workers.map(({ states: _, waiting: __, ...w }) => w),
    rows,
    walkKnown,
    travel: states.filter((s) => !s.startsWith("mina-") && total(s, (x) => x.walk) > 0).map((state) => {
      const samples = total(state, (s) => s.samples);
      return { state, seconds: perWorker(state, (s) => s.walk), samples, reachPercent: samples ? 100 * total(state, (s) => s.reach) / samples : null };
    }).sort((a, b) => b.seconds - a.seconds),
    standing: states.filter((s) => total(s, (x) => x.stillSamples) > 0).map((state) => {
      const samples = total(state, (s) => s.stillSamples);
      return { state, seconds: perWorker(state, (s) => s.still), samples, reachPercent: 100 * total(state, (s) => s.stillReach) / samples };
    }).sort((a, b) => b.seconds * b.reachPercent - a.seconds * a.reachPercent),
    elections: elections(made, batches),
    tasks: summarize(tasks, rates),
    mining: states.filter((s) => s.startsWith("mina-"))
      .map((state) => ({ state, walking: perWorker(state, (s) => s.walk), still: perWorker(state, (s) => s.still) })),
    distance: states.map((state) => ({ state, blocks: perWorker(state, (s) => s.distance) }))
      .filter((d) => d.blocks >= 0.05).sort((a, b) => b.blocks - a.blocks),
    longest: stretches.sort((a, b) => b.seconds - a.seconds).slice(0, LONGEST),
    blocksPerSecond: mean((w) => (w.blocks !== null && w.seconds > 0 ? w.blocks / w.seconds : null)),
    priorities: states.filter((s) => !isMining(s)).map((state) => ({
      state,
      seconds: perWorker(state, (s) => s.seconds),
      perSector: mean((w) => (w.sectors ? secondsIn(w, [state]) / w.sectors : null)),
      ceiling: mean((w) => {
        const rest = w.seconds - secondsIn(w, [state]);
        return w.blocks !== null && rest > 0 ? w.blocks / rest : null;
      }),
    })).sort((a, b) => (b.perSector ?? b.seconds) - (a.perSector ?? a.seconds)),
  };
}

const num = (value: number | null | undefined, digits = 1): string =>
  value === null || value === undefined ? "—" : value.toLocaleString("es-CL", { minimumFractionDigits: digits, maximumFractionDigits: digits });

const table = (head: readonly string[], body: readonly (readonly string[])[]): string =>
  [`| ${head.join(" | ")} |`, `|${head.map(() => "---").join("|")}|`, ...body.map((r) => `| ${r.join(" | ")} |`)].join("\n");

/** El informe en Markdown; los segundos son la media por worker. */
export function render(p: Profile): string {
  const sum = (value: (w: Profile["workers"][number]) => number | null): number => p.workers.reduce((n, w) => n + (value(w) ?? 0), 0);
  const noWalk = "No disponible: ningún tick trae `walk`.";
  return [
    "# Perfil del worker",
    `Corridas: ${p.runs.join(", ")}`,
    `${p.workers.length} workers (cada worker de cada corrida cuenta uno). En total: ${num(sum((w) => w.seconds), 0)} s atribuidos, `
      + `${sum((w) => w.sectors)} sectores excavados, ${sum((w) => w.blocks)} bloques. `
      + `Huecos (saltos de más de 1 s, fuera de los estados): ${sum((w) => w.gaps)}, ${num(sum((w) => w.gapSeconds))} s.`,
    ...(p.warnings.length > 0 ? [p.warnings.map((w) => `- Aviso: ${w}`).join("\n")] : []),
    "## 1. Tiempo por estado (media de los workers)",
    table(["Grupo", "Estado", "s", "mín–máx s", "%", "% sin esperas", "s/sector", "s/1.000 bloques"], p.rows.map((r) => {
      return [r.state === null ? `**${r.group}**` : "", r.state === null ? "" : `\`${r.state}\``, num(r.seconds.mean),
        `${num(r.seconds.min)}–${num(r.seconds.max)}`, num(r.percent), num(r.percentNoWait), num(r.perSector), num(r.per1000)];
    })),
    "## Tareas: cuánto cuesta cada una",
    ...renderTasks(p),
    "## 2. Viaje aprovechable (`walk` sin `mina-*`)",
    !p.walkKnown ? noWalk : table(["Estado", "s por worker", "muestras", "% `reach: true`", "s con alcance (estimado)"], p.travel.map((t) =>
      [`\`${t.state}\``, num(t.seconds), String(t.samples), num(t.reachPercent), num(t.reachPercent === null ? null : t.seconds * t.reachPercent / 100)])),
    "### Parado con algo al alcance",
    p.standing.length === 0 ? "No disponible: ningún tick parado trae `reach`."
      : table(["Estado", "s parado por worker", "muestras", "% `reach: true`", "s con alcance (estimado)"], p.standing.map((t) =>
        [`\`${t.state}\``, num(t.seconds), String(t.samples), num(t.reachPercent), num(t.seconds * t.reachPercent / 100)])),
    "## 3. Minado caminando y parado (s por worker)",
    !p.walkKnown || p.mining.length === 0 ? noWalk : table(["Estado", "caminando", "parado"], p.mining.map((m) => [`\`${m.state}\``, num(m.walking), num(m.still)])),
    "## 4. Distancia recorrida (bloques por worker)",
    table(["Estado", "bloques"], p.distance.map((d) => [`\`${d.state}\``, num(d.blocks)])),
    "## 5. Tramos más largos de un mismo estado",
    table(["Estado", "Worker", ...(p.runs.length > 1 ? ["Corrida"] : []), "inicio s", "duración s", "posición"], p.longest.map((s) =>
      [`\`${s.state}\``, s.worker, ...(p.runs.length > 1 ? [s.run] : []), num(s.start), num(s.seconds),
        s.pos ? s.pos.map((v) => Math.floor(v)).join(" ") : "—"])),
    "## 6. Prioridades (todo lo que no es golpear un bloque)",
    `Ritmo actual: ${num(p.blocksPerSecond, 2)} bloques/s por worker. La última columna es un cálculo, no una medición: `
      + "cota máxima del ritmo si ese estado costara cero y lo demás no cambiara. Las cotas no se suman.",
    table(["Estado", "s por worker", "s/sector", "cota bloques/s", "cota de mejora %"], p.priorities.map((x) =>
      [`\`${x.state}\``, num(x.seconds), num(x.perSector), num(x.ceiling, 2),
        num(x.ceiling !== null && p.blocksPerSecond ? 100 * (x.ceiling / p.blocksPerSecond - 1) : null)])),
    "## 7. Elecciones",
    ...renderElections(p),
  ].join("\n\n") + "\n";
}

const point = (p: readonly number[]): string => p.map((v) => Math.floor(v)).join(" ");

function renderTasks({ tasks: t, runs }: Profile): string[] {
  if (t.summary.length === 0) return ["No disponible: ningún tick trae `do`."];
  return [
    `Totales de todos los workers. Vara de medir: un bloque de piedra cuesta ${num(t.secondsPerStone, 3)} s de \`mina-piedra\` y un mineral de dentro `
      + `del sector ${num(t.secondsPerOre, 3)} s de \`mina-mineral\`. Son solo los ticks golpeando, sin pausas, así que los «bloques de piedra» `
      + "equivalentes son lo máximo que se habría picado en ese tiempo.",
    table(["Tarea", "cuántas", "media s", "mediana s", "peor s", "unidades", "s/unidad", "sin provecho", "caminando %", "actuando %", "parado %",
      "≈ piedra por tarea", "≈ piedra por unidad"], t.summary.map((s) => [s.kind, String(s.count), num(s.mean), num(s.median), num(s.max),
      s.units === null ? "—" : String(s.units), num(s.perUnit, 2),
      s.wasted === null ? "—" : `${s.wasted.count} (${num(s.wasted.seconds)} s)`,
      num(s.walkingPercent), num(s.actingPercent), num(s.idlePercent), num(s.stonePerTask, 0), num(s.stonePerUnit)])),
    "Unidades: minerales sacados y huecos tapados (pared), objetos recogidos, montones entregados o guardados (depósito y mochila), "
      + "bloques (excavar). «Sin provecho» son tareas con 0 unidades: no entran en s/unidad.",
    "### Las 10 más caras por unidad de cada tipo",
    table(["Tarea", "Worker", ...(runs.length > 1 ? ["Corrida"] : []), "segundo", "lugar", "duración s", "unidades", "s/unidad"], t.worst.map((w) =>
      [w.kind, w.worker, ...(runs.length > 1 ? [w.run] : []), num(w.second), w.pos ? point(w.pos) : "—", num(w.seconds),
        w.units === null ? "—" : String(w.units), num(w.units ? w.seconds / w.units : null, 2)])),
  ];
}

function renderElections({ elections: e, runs }: Profile): string[] {
  if (e.types.length === 0) return ["No disponible: ningún tick trae `choice`."];
  return [
    "Totales de todos los workers, no medias. La distancia es en línea recta desde los pies al centro del bloque: el más cercano así no "
      + "siempre es el mejor (paredes, desniveles). Señala dónde mirar, no es un veredicto.",
    table(["Tipo", "elecciones", "% no al más cercano", "bloques de más (media de esas)", "caminado (media)", "en recta (media)", "llegó"],
      e.types.map((t) => [`\`${t.of}\``, String(t.count), num(t.notNearestPercent), num(t.extraMean), num(t.walkedMean), num(t.straightMean),
        String(t.arrived)])),
    "«Caminado» y «en recta» van desde la elección hasta llegar al alcance del destino o, si no llega, hasta la siguiente elección del mismo tipo.",
    "### Orden de cada tanda",
    "Aproximado: el orden corto (vecino más próximo y 2-opt, en línea recta) conoce desde el inicio puntos que aparecieron a mitad de la tanda, "
      + "ignora paredes y el orden real se suma de destino a destino, no por donde caminó.",
    e.batches.length === 0 ? "Ninguna tanda con dos destinos o más."
      : table(["Tipo", "tandas", "puntos", "orden real (bloques)", "orden corto (bloques)", "de más", "% de más"], e.batches.map((b) =>
        [`\`${b.of}\``, String(b.batches), String(b.points), num(b.real), num(b.short), num(b.real - b.short),
          num(b.short > 0 ? 100 * (b.real / b.short - 1) : null)])),
    "### Las 10 elecciones con más bloques de más",
    e.worst.length === 0 ? "Todas fueron al más cercano."
      : table(["Tipo", "Worker", ...(runs.length > 1 ? ["Corrida"] : []), "segundo", "posición", "elegido", "más cercano", "de más"], e.worst.map((w) =>
        [`\`${w.of}\``, w.worker, ...(runs.length > 1 ? [w.run] : []), num(w.second), point(w.pos), point(w.to), point(w.nearest), num(w.extra)])),
  ];
}
