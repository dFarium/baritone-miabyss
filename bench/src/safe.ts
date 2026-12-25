/**
 * El cuarto seguro de `bench:orq` (docs/16-seguridad.md) y la parte pura de sus pruebas: se juzga con lo que anotó el
 * worker (retiradas y muerte, con reloj de pared) cruzado con las roturas que registró el servidor.
 */
import type { ClientTick, ServerEvent } from "./metrics.ts";
import type { Box, Vec3 } from "./terrain.ts";

/** Lo que dura en el mundo el `item_display` de las pruebas de amenaza. */
export const THREAT_SECONDS = 20;
export const THREAT_MODELS = { amenaza: "modelengine:silkfang/body", inofensivo: "modelengine:praying_skeleton_1/body" } as const;
const THREAT_TAG = "bench_threat";
/** Desde que aparece la amenaza hasta que el worker anota la retirada. */
const REACTION_MS = 1_000;
/** La calma que exige el mod antes de volver (docs/16), con medio segundo de margen por el reloj. */
const CALM_MS = 30_000 - 500;

export interface SafeRoom {
  /** La sala, la puerta y el paso desde el nicho; para vaciar antes de `setup` y declarar como huecos. */
  readonly carve: readonly Box[];
  readonly setup: readonly string[];
  readonly room: Box;
  readonly door: Vec3;
  /** Un sitio por worker. */
  readonly stands: readonly Vec3[];
}

/**
 * Al oeste del nicho, a la altura de la fila de la puerta, con una columna de roca en medio: en la pared del oeste del
 * nicho van la mesa y los cofres empotrados, y el aire sobre un cofre abriría una ventana al cuarto.
 */
export function safeRoom({ min }: Box, workers: number): SafeRoom {
  const y = min.y;
  const z = min.z - 1;
  const door: Vec3 = { x: min.x - 2, y, z };
  const columns = Math.max(1, Math.ceil(workers / 2));
  const tall = (x1: number, x2: number, z1: number): Box => ({ min: { x: x1, y, z: z1 }, max: { x: x2, y: y + 1, z } });
  const room = tall(door.x - columns, door.x - 1, z - 1);
  return {
    carve: [room, tall(door.x, door.x, z), tall(min.x - 1, min.x - 1, z)],
    setup: ["lower", "upper"].map((half, i) => `setblock ${door.x} ${y + i} ${z} minecraft:oak_door[facing=east,half=${half}]`),
    room,
    door,
    stands: Array.from({ length: workers }, (_, i) => ({ x: door.x - 1 - Math.floor(i / 2), y, z: z - i % 2 })),
  };
}

export const inRoom = ({ min, max }: Box, [x, y, z]: readonly [number, number, number]): boolean =>
  x >= min.x && x < max.x + 1 && y >= min.y - 0.1 && y < max.y + 1 && z >= min.z && z < max.z + 1;

/** Sobre el worker, por encima de los 5 bloques en que ya no importa verlo: esa columna está abierta. */
export const summonThreat = ([x, y, z]: readonly [number, number, number], model: string, above = 6): string =>
  `summon minecraft:item_display ${x.toFixed(2)} ${(y + above).toFixed(2)} ${z.toFixed(2)} {Tags:["${THREAT_TAG}"],item:{id:"minecraft:paper",count:1,components:{"minecraft:item_model":"${model}"}}}`;
export const removeThreat = `kill @e[type=minecraft:item_display,tag=${THREAT_TAG}]`;

export interface SafetyData {
  readonly room: Box;
  /** Cuándo apareció y se quitó la amenaza, en reloj de pared; null fuera de esas pruebas. */
  readonly threat: { readonly from: number; readonly to: number } | null;
  /** La puerta quedó cerrada con el worker dentro; null si no hubo que mirarlo. */
  readonly doorClosed: boolean | null;
  /** Lo comprobado tras `--prueba=muerte`; null en las demás. */
  readonly death: {
    readonly worker: string;
    /** El worker acabó dentro del cuarto. */
    readonly sheltered: boolean;
    readonly reactivated: boolean;
    /** Eventos `worker_dead` en la base. */
    readonly events: number;
  } | null;
}

export interface SafetyMetrics {
  readonly retiradas?: number;
  readonly muertes?: number;
  readonly segundosRetirado?: number;
}

interface Retreat { readonly from: number; to: number | null; readonly cause: string }

export function evaluateSafety(test: string, data: SafetyData | null, workers: readonly { readonly name: string; readonly ticks: readonly ClientTick[] }[],
  breaks: readonly ServerEvent[], assignments: readonly { readonly worker: string; readonly from: number }[], toleranceMs: number): {
  readonly motivos: string[]; readonly metrics: SafetyMetrics;
} {
  if (!data) return { motivos: [], metrics: {} };
  const motivos: string[] = [];
  const retreats = new Map<string, Retreat[]>();
  const deaths: { worker: string; ms: number }[] = [];
  let retreated = 0;
  let last = 0;
  for (const { name, ticks } of workers) {
    const own: Retreat[] = [];
    retreats.set(name, own);
    for (const { safety, ms } of ticks) {
      if (ms === undefined) continue;
      last = Math.max(last, ms);
      if (safety?.retreat !== undefined) own.push({ from: ms, to: null, cause: safety.retreat });
      if (safety?.back && own.at(-1)?.to === null) own.at(-1)!.to = ms;
      if (safety?.died) deaths.push({ worker: name, ms });
    }
    for (const { from, to } of own) {
      retreated += (to ?? last) - from;
      // La última rotura en vuelo llega al servidor algo después de decidir la retirada.
      const during = breaks.filter((e) => e.player === name && e.ms! > from + toleranceMs && e.ms! < (to ?? Infinity)).length;
      if (during > 0) motivos.push(`${during} roturas de ${name} mientras estaba retirado`);
    }
  }
  const all = [...retreats].flatMap(([worker, list]) => list.map((retreat) => ({ worker, ...retreat })));

  if (data.doorClosed === false) motivos.push("la puerta del cuarto seguro quedó abierta");
  if (test === "amenaza") {
    const [first] = all;
    if (!data.threat) motivos.push("la amenaza no llegó a ponerse");
    else if (all.length !== 1) motivos.push(`${all.length} retiradas en vez de 1`);
    else {
      const reaction = first!.from - data.threat.from;
      if (reaction > REACTION_MS) motivos.push(`tardó ${reaction} ms en retirarse`);
      if (first!.to === null) motivos.push("no volvió de la retirada");
      else {
        if (first!.to - first!.from < CALM_MS) motivos.push(`volvió a los ${Math.round((first!.to - first!.from) / 1e3)} s, sin esperar la calma`);
        const ticks = workers.find((w) => w.name === first!.worker)!.ticks;
        if (!ticks.some((t) => t.ms !== undefined && t.ms >= first!.from && t.ms <= first!.to! && t.pos && inRoom(data.room, t.pos))) {
          motivos.push("se retiró sin llegar al cuarto seguro");
        }
      }
    }
  } else if (all.length > 0) {
    motivos.push(`retirada inesperada de ${all[0]!.worker} (${all[0]!.cause})`);
  }
  if (test === "inofensivo") {
    if (!data.threat) motivos.push("el mob inofensivo no llegó a ponerse");
    else if (!breaks.some((e) => e.ms! >= data.threat!.from && e.ms! <= data.threat!.to)) motivos.push("no rompió nada con el mob inofensivo delante");
  }

  if (test === "muerte") {
    const death = data.death;
    if (deaths.length !== 1) motivos.push(`${deaths.length} muertes anotadas en vez de 1`);
    if (!death) motivos.push("no se llegó a comprobar la muerte");
    else {
      const dead = deaths.find((d) => d.worker === death.worker);
      if (dead) {
        const after = breaks.filter((e) => e.player === death.worker && e.ms! > dead.ms + toleranceMs).length;
        if (after > 0) motivos.push(`${after} roturas de ${death.worker} después de morir`);
        if (assignments.some((a) => a.worker === death.worker && a.from > dead.ms)) motivos.push(`${death.worker} recibió trabajo estando muerto`);
        if (!breaks.some((e) => e.player !== death.worker && e.ms! > dead.ms)) motivos.push("nadie siguió excavando tras la muerte");
      }
      if (!death.sheltered) motivos.push(`${death.worker} no acabó en el cuarto seguro`);
      if (!death.reactivated) motivos.push(`${death.worker} no quedó disponible al reactivarlo`);
      if (death.events !== 1) motivos.push(`${death.events} avisos worker_dead en vez de 1`);
    }
  } else if (deaths.length > 0) {
    motivos.push(`${deaths[0]!.worker} murió`);
  }

  return { motivos, metrics: { retiradas: all.length, muertes: deaths.length, segundosRetirado: Number((retreated / 1e3).toFixed(1)) } };
}
