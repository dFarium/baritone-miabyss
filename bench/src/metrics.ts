import { ackLatency, findFlickers, spread, type ProbeEvent, type Spread } from "./analyze.ts";
import { percentile } from "./stats.ts";
import { volume, type Box } from "./terrain.ts";

/** Un tick de `bench-client`; `tNanos` es el final del tick. */
export interface ClientTick {
  readonly tNanos: number;
  readonly onGround: boolean;
  readonly haste: number;
  readonly destroying: boolean;
  readonly activity: string;
  /** Paquetes enviados al servidor en este tick. */
  readonly sent: number;
}

export interface ServerEvent { readonly type: string; readonly pos: readonly [number, number, number]; readonly cancelled?: boolean }

export interface PluginSummary { readonly ticks: number; readonly seconds: number; readonly breaks: number; readonly msptP95: number }

export interface RunData {
  readonly box: Box;
  readonly haste: boolean;
  readonly startNanos: number;
  readonly endNanos: number;
  readonly ticks: readonly ClientTick[];
  /** Registro de `mining-probe`; puede incluir eventos de fuera de la ventana. */
  readonly probe: readonly ProbeEvent[];
  readonly server: readonly ServerEvent[];
  readonly plugin: PluginSummary;
  /** El controlador dio el volumen por terminado antes de agotar la ventana. */
  readonly complete: boolean;
  /** Bloques que faltan en el volumen según el mundo. */
  readonly missing: number;
  /** Objetos en el inventario al terminar; null si los bloques no sueltan nada. */
  readonly collected: number | null;
  /** Medido antes y después de la ventana. */
  readonly rtt: { readonly expected: number; readonly measured: readonly number[] };
}

export interface RunMetrics {
  readonly valida: boolean;
  readonly motivos: string[];
  readonly bloquesPorSegundo: number;
  /** Sin contar los ticks en que se esperaba un teletransporte (solo `rafaga`). */
  readonly bloquesPorSegundoActivo: number;
  readonly despejados: number;
  readonly fueraDelVolumen: number;
  readonly segundos: number;
  /** Porcentaje de ticks por categoría. */
  readonly ticks: Record<string, number>;
  readonly reintentos: number;
  readonly revertidas: number;
  /** Por causa: cuántos y cuánto tiempo se vio el bloque, en ms. */
  readonly parpadeos: Record<string, { readonly total: number; readonly visibleMs: Spread | null }>;
  readonly confirmacionMs: Spread | null;
  /** Solo si el controlador dio el volumen por terminado: bloques que dejó. */
  readonly restos: number | null;
  /** Objetos recogidos por cada 100 bloques rotos; cada bloque suelta uno. */
  readonly recogidoPct: number | null;
  readonly paquetesPorSegundo: number;
  readonly msptP95: number;
  readonly tps: number;
  readonly rttMs: number[];
}

/** Más que esto indica un teletransporte atascado, no el coste normal de moverse. */
const MAX_MOVING = 0.3;

const inside = ({ min, max }: Box, [x, y, z]: readonly [number, number, number]): boolean =>
  x >= min.x && x <= max.x && y >= min.y && y <= max.y && z >= min.z && z <= max.z;

const round = (value: number, digits = 2): number => Number(value.toFixed(digits));

/** Índice del tick que contiene ese instante: el primero que termina en él o después. */
function tickAt(ticks: readonly ClientTick[], tNanos: number): number {
  let [low, high] = [0, ticks.length];
  while (low < high) {
    const middle = (low + high) >> 1;
    if (ticks[middle]!.tNanos < tNanos) low = middle + 1; else high = middle;
  }
  return low;
}

export function categorize(ticks: readonly ClientTick[], breaks: readonly ProbeEvent[]): string[] {
  const broke = new Set(breaks.map((e) => tickAt(ticks, e.tNanos)));
  return ticks.map((tick, i) => {
    if (broke.has(i)) return "rompe";
    if (tick.destroying) return "pica";
    if (tick.activity === "traslada") return "traslada";
    return tick.onGround ? tick.activity : "en el aire";
  });
}

export function evaluate(run: RunData): RunMetrics {
  const seconds = (run.endNanos - run.startNanos) / 1e9;
  const actions = run.probe.filter((e) => e.type === "action" && e.tNanos >= run.startNanos && e.tNanos <= run.endNanos);
  const starts = actions.filter((e) => String(e.action).startsWith("START"));
  const finished = actions.filter((e) => String(e.action).startsWith("STOP") || (String(e.action).startsWith("START") && Number(e.progressPerTick) >= 1));
  const categories = categorize(run.ticks, finished);
  const share = (name: string) => categories.filter((c) => c === name).length / categories.length;

  const broken = new Set<string>();
  let outside = 0;
  for (const event of run.server) {
    if (event.type !== "break" || event.cancelled) continue;
    if (inside(run.box, event.pos)) broken.add(event.pos.join()); else outside++;
  }

  const attempts = new Map<string, number>();
  for (const event of starts) attempts.set(String(event.pos), (attempts.get(String(event.pos)) ?? 0) + 1);
  const positions = Math.max(attempts.size, 1);
  // Un bloque puede reaparecer poco después de cerrar la ventana.
  const flickers = findFlickers(run.probe.filter((e) => e.tNanos >= run.startNanos));
  const kinds = Object.fromEntries([...new Set(flickers.map((f) => f.kind))].map((kind) => {
    const list = flickers.filter((f) => f.kind === kind);
    return [kind, { total: list.length, visibleMs: spread(list.flatMap((f) => f.visibleMs ?? [])) }];
  }));

  const tps = run.plugin.ticks / run.plugin.seconds;
  const reasons = [
    tps < 19.8 && `el servidor bajó a ${tps.toFixed(2)} TPS`,
    run.plugin.msptP95 > 50 && `MSPT p95 de ${run.plugin.msptP95.toFixed(1)}`,
    run.ticks.length < seconds * 20 * 0.99 && `el cliente perdió ticks: ${run.ticks.length} de ${Math.round(seconds * 20)}`,
    run.rtt.measured.some((ms) => Math.abs(ms - run.rtt.expected) > Math.max(5, run.rtt.expected * 0.05))
      && `RTT de ${run.rtt.measured.map((ms) => ms.toFixed(1)).join(" y ")} ms en vez de ${run.rtt.expected}`,
    share("traslada") > MAX_MOVING && `${(100 * share("traslada")).toFixed(0)} % de la ventana en traslados`,
    broken.size !== run.missing && `el plugin cuenta ${broken.size} bloques y el mundo ${run.missing}`,
    run.ticks.some((t) => t.haste !== (run.haste ? 2 : 0)) && "Haste distinto del pedido en algún tick",
    broken.size === 0 && "no se rompió ningún bloque",
  ].filter((reason) => reason !== false);

  return {
    valida: reasons.length === 0,
    motivos: reasons,
    bloquesPorSegundo: round(broken.size / seconds),
    bloquesPorSegundoActivo: round(broken.size / (seconds * (1 - share("traslada")))),
    despejados: broken.size,
    fueraDelVolumen: outside,
    segundos: round(seconds),
    ticks: Object.fromEntries([...new Set(categories)].map((name) => [name, round(100 * share(name), 1)] as const).sort((a, b) => b[1] - a[1])),
    reintentos: round([...attempts.values()].filter((n) => n > 1).length / positions, 4),
    revertidas: round(new Set(flickers.map((f) => f.pos.join())).size / positions, 4),
    parpadeos: kinds,
    confirmacionMs: spread(ackLatency(run.probe.filter((e) => e.tNanos >= run.startNanos))),
    restos: run.complete ? volume(run.box) - run.missing : null,
    recogidoPct: run.collected === null || broken.size === 0 ? null : round(100 * run.collected / broken.size, 1),
    paquetesPorSegundo: round(run.ticks.reduce((sum, t) => sum + t.sent, 0) / seconds, 1),
    msptP95: round(run.plugin.msptP95),
    tps: round(tps),
    rttMs: run.rtt.measured.map((ms) => round(ms, 1)),
  };
}

export interface Aggregate { readonly escenario: string; readonly n: number; readonly valores: readonly number[]; readonly mediana: number; readonly min: number; readonly max: number; readonly ampliar: boolean }

/** `ampliar` pide más repeticiones cuando el rango supera el 10 % de la mediana. */
export function aggregate(scenario: string, rates: readonly number[]): Aggregate {
  const [min, max, mid] = [Math.min(...rates), Math.max(...rates), percentile(rates, 50)];
  return { escenario: scenario, n: rates.length, valores: rates, mediana: round(mid), min, max, ampliar: max - min > mid * 0.1 };
}
