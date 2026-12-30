import { ackLatency, findFlickers, spread, type ProbeEvent, type Spread } from "./analyze.ts";
import type { Choice } from "./choices.ts";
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
  readonly pos?: readonly [number, number, number];
  /** Estado del `Worker` y orden del runner recibida en este tick; solo con el controlador propio. */
  readonly state?: string;
  readonly order?: string;
  /** Un viaje al depósito empieza (motivo y casillas libres) o termina el traspaso (montones). */
  readonly deposit?: { readonly reason?: string; readonly free?: number; readonly stacks?: number; readonly burned?: number; readonly picks?: number;
    readonly packed?: number; readonly unpacked?: number; readonly packFailed?: string };
  /** Retirada, vuelta, muerte o reactivación del tick en que ocurre (docs/16). */
  readonly safety?: { readonly retreat?: string; readonly back?: boolean; readonly distance?: number; readonly calmSeconds?: number;
    readonly died?: { readonly cause: string; readonly x: number; readonly y: number; readonly z: number }; readonly reactivated?: boolean };
  /** Reloj de pared: con pociones o comida en juego (con hambre, vida y lo consumido o que faltó) o durante una retirada. */
  readonly ms?: number;
  readonly food?: number;
  readonly health?: number;
  readonly consume?: { readonly drank?: number; readonly ate?: number; readonly missing?: "potion" | "food"; readonly consumeFailed?: string };
  /** Asignación que lleva el worker en este tick. */
  readonly assignment?: number;
  /** Traza de docs/19: faltan en las corridas anteriores a ella. */
  readonly do?: string;
  readonly walk?: boolean;
  readonly block?: readonly [number, number, number];
  readonly goal?: readonly [number, number, number];
  readonly item?: string;
  readonly reach?: boolean;
  /** Solo en el tick en que elige un destino nuevo. */
  readonly choice?: Choice;
  readonly yaw?: number;
  readonly pitch?: number;
}

export interface ServerEvent { readonly type: string; readonly pos: readonly [number, number, number]; readonly cancelled?: boolean; readonly state?: string; readonly player?: string;
  /** Reloj monótono del equipo, el mismo que usan los ticks del cliente. */
  readonly tNanos?: number;
  /** Reloj de pared en milisegundos, para cruzar con la base del orquestador. */
  readonly ms?: number;
  /** En `pickup` y `deposit`. */
  readonly item?: string; readonly amount?: number }

export interface PluginSummary { readonly ticks: number; readonly seconds: number; readonly breaks: number; readonly msptP95: number; readonly msptMax?: number;
  /** Objeto -> cantidad que apareció durante la corrida, y que sigue en el suelo al parar. */
  readonly drops: ItemCounts; readonly ground: ItemCounts;
  /** Lo que recibió el cofre sin fondo (`/bench sink`). */
  readonly deposited?: ItemCounts;
  /** Objetos destruidos por daño (la lava), por tipo. */
  readonly burned?: ItemCounts;
  /** Objetos que el servidor hizo desaparecer, y edades al recogerlos (null si no se recogió ninguno). */
  readonly despawned: ItemCounts; readonly pickupAge: AgeSummary | null; readonly pickupTimer: AgeSummary | null }

/** En ticks; `old` cuenta los que llegan a 3600, la edad que el controlador considera urgente. */
export interface AgeSummary { readonly n: number; readonly median: number; readonly p95: number; readonly max: number; readonly old: number }

export type ItemCounts = Readonly<Record<string, number>>;

/** Lo que se sabe del ritmo del servidor. Sin `bench-probe` sale de comandos y puede no poder medirse. */
export interface ServerLoad { readonly ticks: number | null; readonly seconds: number; readonly msptP95: number | null; readonly breaks?: number }

export interface RunData {
  readonly box: Box;
  readonly haste: boolean;
  readonly startNanos: number;
  readonly endNanos: number;
  readonly ticks: readonly ClientTick[];
  /** Registro de `mining-probe`; puede incluir eventos de fuera de la ventana. */
  readonly probe: readonly ProbeEvent[];
  /** Eventos de `bench-probe`; null en un servidor sin él, donde solo cuenta el mundo. */
  readonly server: readonly ServerEvent[] | null;
  readonly plugin: ServerLoad;
  /** Sin `bench-probe`: bloques que faltan alrededor del volumen según el mundo. */
  readonly outsideWorld?: number;
  /** El servidor repone mineral en posiciones ya rotas (`Variant.repone`). */
  readonly refills?: boolean;
  /** El controlador dio el volumen por terminado antes de agotar la ventana. */
  readonly complete: boolean;
  /** Bloques que faltan en el volumen según el mundo. */
  readonly missing: number;
  /** Objetos en el inventario al terminar; null si los bloques no sueltan nada. */
  readonly collected: number | null;
  /** Por tipo, según `bench-probe` y el inventario; sin ellos solo se tiene `collected`. */
  readonly items?: { readonly dropped: ItemCounts; readonly inventory: ItemCounts; readonly ground: ItemCounts; readonly despawned?: ItemCounts };
  /** Vida de cada entidad al recogerla y su contador de desaparición, que las fusiones rebajan. */
  readonly pickupAge?: AgeSummary | null;
  readonly pickupTimer?: AgeSummary | null;
  /** Huecos del inventario sin ocupar al terminar; solo si los bloques sueltan objetos. */
  readonly freeSlots?: number;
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
  readonly fueraDelVolumen: number | null;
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
  /** Objetos recogidos por cada 100 soltados; sin `bench-probe`, por cada 100 bloques despejados. */
  readonly recogidoPct: number | null;
  readonly objetos: Record<string, { readonly soltados: number; readonly recogidos: number; readonly suelo: number }> | null;
  /** Soltados que no están en el inventario ni en el suelo y no desaparecieron, por tipo; negativo si sobran. */
  readonly perdidos: Record<string, number> | null;
  /** Lo que el servidor hizo desaparecer por edad, por tipo. */
  readonly desaparecidos: ItemCounts | null;
  readonly edadRecogida: AgeSummary | null;
  readonly contadorRecogida: AgeSummary | null;
  readonly paquetesPorSegundo: number;
  readonly msptP95: number | null;
  readonly tps: number | null;
  /** Bloques repuestos sin picar; null si el servidor no repone nada. */
  readonly repuestos: number | null;
  /** Avisos de veta en la ventana y su porcentaje sobre las roturas de stone que contó el servidor. */
  readonly vetas: { readonly avisos: number; readonly pctStone: number | null };
  readonly rttMs: number[];
}

/** Más que esto indica un teletransporte atascado, no el coste normal de moverse. */
const MAX_MOVING = 0.3;

const inside = ({ min, max }: Box, [x, y, z]: readonly [number, number, number]): boolean =>
  x >= min.x && x <= max.x && y >= min.y && y <= max.y && z >= min.z && z <= max.z;

const round = (value: number, digits = 2): number => Number(value.toFixed(digits));

/** Respuesta a `time query gametime`; null si no tiene el formato esperado. */
export function parseGameTime(reply: string): number | null {
  const found = /^The game time is (\d+) tick/i.exec(reply.trim());
  return found ? Number(found[1]) : null;
}

/** Cuántos objetos quitó `clear`; cualquier otra respuesta es un error, para no descuadrar el balance. */
export function parseClear(reply: string): number {
  if (/^No items were found/i.test(reply)) return 0;
  const found = /^Removed (\d+) item/i.exec(reply.trim());
  if (!found) throw new Error(`Respuesta inesperada de clear: ${reply}`);
  return Number(found[1]);
}

/** MSPT p95 según `tick query`; null si la respuesta no lo trae. */
export function parseTickP95(reply: string): number | null {
  const found = /\bP95: (\d+(?:\.\d+)?)ms/i.exec(reply);
  return found ? Number(found[1]) : null;
}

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

/** Criterios de validez compartidos con `bench:team`; `false` cuando se cumplen. */
export function loadReasons(tps: number | null, msptP95: number | null): (string | false)[] {
  return [
    tps === null && "no se pudo medir el TPS",
    tps !== null && tps < 19.8 && `el servidor bajó a ${tps.toFixed(2)} TPS`,
    msptP95 === null && "no se pudo medir el MSPT",
    msptP95 !== null && msptP95 > 50 && `MSPT p95 de ${msptP95.toFixed(1)}`,
  ];
}

export const lostTicks = (ticks: number, seconds: number): string | false =>
  ticks < seconds * 20 * 0.99 && `el cliente perdió ticks: ${ticks} de ${Math.round(seconds * 20)}`;

export const rttReason = ({ expected, measured }: RunData["rtt"]): string | false =>
  measured.some((ms) => Math.abs(ms - expected) > Math.max(5, expected * 0.05))
    && `RTT de ${measured.map((ms) => ms.toFixed(1)).join(" y ")} ms en vez de ${expected}`;

export const wrongHaste = (ticks: readonly ClientTick[], haste: boolean): string | false =>
  ticks.some((t) => t.haste !== (haste ? 2 : 0)) && "Haste distinto del pedido en algún tick";

export function evaluate(run: RunData): RunMetrics {
  const seconds = (run.endNanos - run.startNanos) / 1e9;
  const actions = run.probe.filter((e) => e.type === "action" && e.tNanos >= run.startNanos && e.tNanos <= run.endNanos);
  const starts = actions.filter((e) => String(e.action).startsWith("START"));
  const finished = actions.filter((e) => String(e.action).startsWith("STOP") || (String(e.action).startsWith("START") && Number(e.progressPerTick) >= 1));
  const categories = categorize(run.ticks, finished);
  const share = (name: string) => categories.filter((c) => c === name).length / categories.length;

  const broken = new Set<string>();
  let outside = 0;
  for (const event of run.server ?? []) {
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

  // Sin plugin, o si repone bloques, solo el mundo dice cuánto quedó despejado.
  const cleared = run.server === null || run.refills ? run.missing : broken.size;
  const outsideCount = run.server === null ? run.outsideWorld ?? null : outside;
  const stone = run.server?.filter((e) => e.type === "break" && !e.cancelled && e.state === "minecraft:stone").length ?? 0;
  const found = run.probe.filter((e) => e.type === "oreFind" && e.tNanos >= run.startNanos && e.tNanos <= run.endNanos).length;
  // Con reposición, contar de más es un resultado; contar de menos sigue siendo un error.
  const mismatch = run.server !== null && (run.refills ? broken.size < run.missing : broken.size !== run.missing);

  const objects = run.items ? Object.fromEntries(Object.keys({ ...run.items.dropped, ...run.items.ground, ...run.items.despawned }).sort().map((type) =>
    [type, { soltados: run.items!.dropped[type] ?? 0, recogidos: run.items!.inventory[type] ?? 0, suelo: run.items!.ground[type] ?? 0 }])) : null;
  const total = (key: "soltados" | "recogidos") => Object.values(objects ?? {}).reduce((sum, o) => sum + o[key], 0);
  const [got, expected] = objects ? [total("recogidos"), total("soltados")] : [run.collected, cleared];

  const tps = run.plugin.ticks === null ? null : run.plugin.ticks / run.plugin.seconds;
  const { msptP95 } = run.plugin;
  const reasons = [
    ...loadReasons(tps, msptP95),
    lostTicks(run.ticks.length, seconds),
    rttReason(run.rtt),
    share("traslada") > MAX_MOVING && `${(100 * share("traslada")).toFixed(0)} % de la ventana en traslados`,
    mismatch && `el plugin cuenta ${broken.size} bloques y el mundo ${run.missing}`,
    wrongHaste(run.ticks, run.haste),
    run.freeSlots === 0 && "el inventario se llenó",
    cleared === 0 && "no se rompió ningún bloque",
  ].filter((reason) => reason !== false);

  return {
    valida: reasons.length === 0,
    motivos: reasons,
    bloquesPorSegundo: round(cleared / seconds),
    bloquesPorSegundoActivo: round(cleared / (seconds * (1 - share("traslada")))),
    despejados: cleared,
    fueraDelVolumen: outsideCount,
    segundos: round(seconds),
    ticks: Object.fromEntries([...new Set(categories)].map((name) => [name, round(100 * share(name), 1)] as const).sort((a, b) => b[1] - a[1])),
    reintentos: round([...attempts.values()].filter((n) => n > 1).length / positions, 4),
    revertidas: round(new Set(flickers.map((f) => f.pos.join())).size / positions, 4),
    parpadeos: kinds,
    confirmacionMs: spread(ackLatency(run.probe.filter((e) => e.tNanos >= run.startNanos))),
    restos: run.complete ? volume(run.box) - run.missing : null,
    recogidoPct: got === null || expected === 0 ? null : round(100 * got / expected, 1),
    objetos: objects,
    perdidos: objects && Object.fromEntries(Object.entries(objects)
      .map(([type, o]) => [type, o.soltados - o.recogidos - o.suelo - (run.items?.despawned?.[type] ?? 0)] as const)
      .filter(([, lost]) => lost !== 0)),
    desaparecidos: run.items ? run.items.despawned ?? {} : null,
    edadRecogida: run.pickupAge ?? null,
    contadorRecogida: run.pickupTimer ?? null,
    paquetesPorSegundo: round(run.ticks.reduce((sum, t) => sum + t.sent, 0) / seconds, 1),
    msptP95: msptP95 === null ? null : round(msptP95),
    tps: tps === null ? null : round(tps),
    repuestos: run.refills && run.server !== null ? Math.max(0, broken.size - run.missing) : null,
    vetas: { avisos: found, pctStone: stone === 0 ? null : round(100 * found / stone, 2) },
    rttMs: run.rtt.measured.map((ms) => round(ms, 1)),
  };
}

export interface Aggregate { readonly escenario: string; readonly n: number; readonly valores: readonly number[]; readonly mediana: number; readonly min: number; readonly max: number; readonly ampliar: boolean }

/** `ampliar` pide más repeticiones cuando el rango supera el 10 % de la mediana. */
export function aggregate(scenario: string, rates: readonly number[]): Aggregate {
  const [min, max, mid] = [Math.min(...rates), Math.max(...rates), percentile(rates, 50)];
  return { escenario: scenario, n: rates.length, valores: rates, mediana: round(mid), min, max, ampliar: max - min > mid * 0.1 };
}
