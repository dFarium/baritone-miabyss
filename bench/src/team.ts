import { loadReasons, lostTicks, rttReason, wrongHaste, type ClientTick, type ItemCounts, type PluginSummary, type RunData, type ServerEvent } from "./metrics.ts";
import { TEAM_TERRAIN, teamTerrain, volume, type Box } from "./terrain.ts";

/** Ancho de la franja de cada worker y fondo de sus sectores. */
const STRIP = 16;
export const MAX_WORKERS = (TEAM_TERRAIN.box.max.x - TEAM_TERRAIN.box.min.x + 1) / STRIP;

/** Las primeras `count` franjas del área del equipo. */
export function strips(count: number, passes = 1): Box[] {
  const { min, max } = teamTerrain(passes).box;
  return Array.from({ length: count }, (_, i) => ({
    min: { ...min, x: min.x + STRIP * i }, max: { ...max, x: min.x + STRIP * (i + 1) - 1 },
  }));
}

export const sectorsOf = ({ min, max }: Box): Box[] => Array.from({ length: (max.z - min.z + 1) / STRIP }, (_, i) => ({
  min: { ...min, z: min.z + STRIP * i }, max: { ...max, z: min.z + STRIP * (i + 1) - 1 },
}));

/**
 * ¿Puede `worker` empezar la pasada `pass` (desde 1)? Sus vecinos inmediatos deben haber terminado la `pass - 2`:
 * nadie va más de una pasada por detrás. `done` son las pasadas terminadas por cada uno.
 */
export const mayStart = (pass: number, done: readonly number[], worker: number): boolean =>
  [done[worker - 1], done[worker + 1]].every((neighbour) => neighbour === undefined || neighbour >= pass - 2);

export const teamBox = (boxes: readonly Box[]): Box => ({ min: boxes[0]!.min, max: boxes.at(-1)!.max });

/** La caja en el formato de los mensajes al cliente. */
export const corners = ({ min, max }: Box): number[] => [min.x, min.y, min.z, max.x, max.y, max.z];

/** Adapta la línea de comandos que dejó Gradle a un worker: su canal, su carpeta y su nombre. */
export function gameCommand(template: readonly string[], controlPort: number, gameDir: string, name: string): string[] {
  const args = template.map((arg) => arg.startsWith("-Dbench.control=") ? `-Dbench.control=${controlPort}` : arg);
  const dir = args.indexOf("--gameDir");
  if (dir < 0 || !template.some((arg) => arg.startsWith("-Dbench.control="))) throw new Error("La línea de comandos del juego no es la esperada");
  args[dir + 1] = gameDir;
  return [...args, "--username", name];
}

export interface WorkerData {
  readonly name: string;
  readonly strip: Box;
  readonly ticks: readonly ClientTick[];
  readonly startNanos: number;
  readonly endNanos: number;
  readonly complete: boolean;
  readonly abandoned: number;
  /** Bloques que quedan en su franja según el mundo. */
  readonly left: number;
  /** Retirado por RCON al acabar cada sector más lo que tiene al final. */
  readonly collected: ItemCounts;
  readonly freeSlots: number;
  /** Cuándo empezó y terminó cada pasada, en segundos desde el arranque de la corrida. */
  readonly passes: readonly PassTimes[];
}

export interface PassTimes { readonly inicio: number; readonly fin: number | null }

export interface TeamData {
  readonly workers: readonly WorkerData[];
  readonly server: readonly ServerEvent[];
  readonly plugin: PluginSummary;
  readonly rtt: RunData["rtt"];
  /** En bytes. */
  readonly lowestFree: number;
}

export interface WorkerMetrics {
  readonly nombre: string;
  readonly bloquesPorSegundo: number;
  readonly segundos: number;
  readonly roturas: number;
  readonly fuera: number;
  readonly paquetesPorSegundo: number;
  readonly recogidos: number;
  readonly abandonos: number;
  readonly restos: number;
  readonly segundosEspera: number;
  readonly bloquesPorSegundoSinEspera: number;
  readonly pasadas: readonly PassTimes[];
}

export interface TeamMetrics {
  readonly valida: boolean;
  readonly motivos: string[];
  readonly workers: WorkerMetrics[];
  readonly restos: number;
  readonly fueraDelArea: number;
  readonly objetos: Record<string, { readonly soltados: number; readonly recogidos: number; readonly suelo: number; readonly desaparecidos: number; readonly perdidos: number }>;
  readonly tps: number;
  readonly msptP95: number;
  readonly msptMax: number | null;
  readonly memoriaLibreMinimaGB: number;
  readonly bloquesPorSegundoSumados: number;
  readonly segundos: number;
  readonly rttMs: number[];
}

const inside = ({ min, max }: Box, [x, y, z]: readonly [number, number, number]): boolean =>
  x >= min.x && x <= max.x && y >= min.y && y <= max.y && z >= min.z && z <= max.z;

const round = (value: number, digits = 2): number => Number(value.toFixed(digits));

/** Segundos en que la actividad registrada fue "espera". */
const waiting = (ticks: readonly ClientTick[]): number =>
  ticks.reduce((sum, t, i) => i > 0 && t.activity === "espera" ? sum + (t.tNanos - ticks[i - 1]!.tNanos) / 1e9 : sum, 0);

export function evaluateTeam(run: TeamData): TeamMetrics {
  const breaks = run.server.filter((e) => e.type === "break" && !e.cancelled);
  const area = teamBox(run.workers.map((w) => w.strip));
  const reasons: (string | false)[] = [];
  const workers = run.workers.map((w): WorkerMetrics => {
    const seconds = (w.endNanos - w.startNanos) / 1e9;
    const own = breaks.filter((e) => e.player === w.name);
    // Posiciones distintas: con Orey una misma posición puede romperse dos veces.
    const broken = new Set(own.filter((e) => inside(w.strip, e.pos)).map((e) => e.pos.join())).size;
    const outside = own.filter((e) => !inside(w.strip, e.pos)).length;
    const cleared = volume(w.strip) - w.left;
    const lost = lostTicks(w.ticks.length, seconds);
    const haste = wrongHaste(w.ticks, true);
    const waited = waiting(w.ticks);
    reasons.push(
      lost && `${w.name}: ${lost}`,
      haste && `${w.name}: ${haste}`,
      !w.complete && `${w.name} no terminó su franja`,
      broken < cleared && `${w.name}: el plugin cuenta ${broken} bloques y el mundo ${cleared}`,
      outside > 0 && `${w.name} rompió ${outside} fuera de su franja`,
      w.freeSlots === 0 && `${w.name}: el inventario se llenó`,
      cleared === 0 && `${w.name} no rompió ningún bloque`,
    );
    return {
      nombre: w.name,
      bloquesPorSegundo: round(cleared / seconds),
      segundos: round(seconds),
      roturas: broken,
      fuera: outside,
      paquetesPorSegundo: round(w.ticks.reduce((sum, t) => sum + t.sent, 0) / seconds, 1),
      recogidos: Object.values(w.collected).reduce((sum, n) => sum + n, 0),
      abandonos: w.abandoned,
      restos: w.left,
      segundosEspera: round(waited),
      bloquesPorSegundoSinEspera: round(cleared / (seconds - waited)),
      pasadas: w.passes,
    };
  });

  const { plugin } = run;
  const despawned = plugin.despawned;
  const types = new Set([plugin.drops, plugin.ground, despawned, ...run.workers.map((w) => w.collected)].flatMap((counts) => Object.keys(counts)));
  const objects = Object.fromEntries([...types].sort().map((type) => {
    const soltados = plugin.drops[type] ?? 0;
    const recogidos = run.workers.reduce((sum, w) => sum + (w.collected[type] ?? 0), 0);
    const suelo = plugin.ground[type] ?? 0;
    const desaparecidos = despawned[type] ?? 0;
    return [type, { soltados, recogidos, suelo, desaparecidos, perdidos: soltados - recogidos - suelo - desaparecidos }];
  }).filter(([, o]) => Object.values(o as object).some((n) => n !== 0)));

  const tps = plugin.ticks / plugin.seconds;
  const motivos = [...loadReasons(tps, plugin.msptP95), rttReason(run.rtt), ...reasons].filter((reason) => reason !== false);
  return {
    valida: motivos.length === 0,
    motivos,
    workers,
    restos: run.workers.reduce((sum, w) => sum + w.left, 0),
    fueraDelArea: breaks.filter((e) => !inside(area, e.pos)).length,
    objetos: objects,
    tps: round(tps),
    msptP95: round(plugin.msptP95),
    msptMax: plugin.msptMax === undefined ? null : round(plugin.msptMax),
    memoriaLibreMinimaGB: round(run.lowestFree / 2 ** 30, 1),
    bloquesPorSegundoSumados: round(workers.reduce((sum, w) => sum + w.bloquesPorSegundo, 0)),
    segundos: round((Math.max(...run.workers.map((w) => w.endNanos)) - Math.min(...run.workers.map((w) => w.startNanos))) / 1e9),
    rttMs: run.rtt.measured.map((ms) => round(ms, 1)),
  };
}
