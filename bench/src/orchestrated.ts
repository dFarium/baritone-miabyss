/**
 * Parte pura de `bench:orq`: el área y la validez de una corrida con el orquestador. Se juzga con lo que registró el
 * servidor (`bench-probe`) y la base del orquestador, nunca con lo que diga el cliente.
 */
import { backpackProblems, type BackpacksData } from "./backpacks.ts";
import type { ClientTick, ItemCounts, PluginSummary, ServerEvent } from "./metrics.ts";
import { arena, PASS_HEIGHT, sunken, type Box, type Terrain, type Vec3 } from "./terrain.ts";
import { LOOSE, ORES } from "./walls.ts";
import { cellKey, rampCells } from "./ramp.ts";
import { durability, pickProblems, type PicksData } from "./picks.ts";
import { evaluateSafety, type SafetyData, type SafetyMetrics } from "./safe.ts";
import { evaluateSupplies, type SuppliesData, type SuppliesMetrics } from "./supplies.ts";

/** Lado de los sectores y alto de los pisos del orquestador. */
export const SECTOR = 16;
export const LAYER = PASS_HEIGHT;
/** Pared por encima del área (pedido del usuario, 2026-12-24): en la superficie, un objeto del borde podía rebotar fuera. */
export const BASIN_DEPTH = 20;
/**
 * Margen entre el reloj de una rotura (servidor de Minecraft) y la vida de su asignación (orquestador); los dos son
 * el reloj de pared de este equipo. Antes: la asignación se guarda antes de enviarse, así que solo cubre la
 * resolución del reloj. Después: el cliente deja de picar antes de entregar, pero sus roturas cruzan la latencia
 * simulada (unos 125 ms de ida) y el orquestador no.
 */
export const TOLERANCE_BEFORE_MS = 100;
export const TOLERANCE_AFTER_MS = 500;

export const ORCHESTRATED_TESTS = ["ninguna", "corte", "orquestador", "relevo", "cofre-lleno", "cofres-llenos", "paredes", "rampa-fluidos", "sin-picos", "amenaza", "inofensivo", "muerte", "correccion", "reinicio"] as const;
export type OrchestratedTest = typeof ORCHESTRATED_TESTS[number];
/** Las que hacen algo a mitad de la corrida; las de cofres solo preparan el depósito. */
export const interrupts = (test: OrchestratedTest): boolean =>
  ["corte", "orquestador", "relevo", "amenaza", "inofensivo", "muerte", "correccion", "reinicio"].includes(test);
/** Los dos tipos de piedra: cada uno con su cuota; valen para parchar y van a los cofres de piedra o a la lava. */
export const STONES = ["minecraft:stone", "minecraft:cobblestone"] as const;
const [STONE, COBBLE] = STONES;
const ROCK: ReadonlySet<string> = new Set(STONES);
/** Lo que se compacta en la mesa (docs/14) y en qué bloque: uno vale 9 unidades. */
export const BLOCKS: Readonly<Record<string, string>> = Object.fromEntries(
  ["coal", "raw_iron", "raw_copper", "raw_gold", "redstone", "lapis_lazuli", "diamond", "emerald"]
    .map((name) => [`minecraft:${name}`, `minecraft:${name === "lapis_lazuli" ? "lapis" : name}_block`]));
const PER_BLOCK = 9;
/** Los mismos objetos con cada bloque contado como sus unidades. */
function unpacked(counts: ItemCounts): ItemCounts {
  const result: Record<string, number> = { ...counts };
  for (const [material, block] of Object.entries(BLOCKS)) {
    if (result[block] === undefined) continue;
    result[material] = (result[material] ?? 0) + result[block] * PER_BLOCK;
    delete result[block];
  }
  return result;
}
/** La cuota que pone el orquestador si no se pide otra. */
const DEFAULT_QUOTA = 34560;

/** El depósito al terminar. */
export interface StorageData {
  /** Lo excavado que hay en cada cofre, en el orden de la configuración; sin el relleno. */
  readonly chests: readonly { readonly category: "stone" | "valuables"; readonly items: ItemCounts }[];
  /** Lo que el orquestador anotó como depositado. */
  readonly registered: ItemCounts;
  /** Con `cofres-llenos`, la espera tras la que se vació un cofre; null si no la hubo. */
  readonly waited: { readonly worker: string; readonly seconds: number } | null;
  /** Con estación de lava: las cuotas pedidas y lo que el servidor vio destruido, por tipo. */
  readonly stoneQuota?: number;
  readonly cobbleQuota?: number;
  readonly burned?: ItemCounts;
  /** Con `--compactar`: hay mesa de trabajo junto al depósito. */
  readonly compacting?: boolean;
}

/** `AxB` sectores a lo largo de X y de Z. */
export function parseSectors(value: string): { readonly columns: number; readonly rows: number } {
  const match = /^([1-8])x([1-4])$/.exec(value);
  if (!match) throw new Error("--sectores debe ser AxB, con A entre 1 y 8 y B entre 1 y 4");
  return { columns: Number(match[1]), rows: Number(match[2]) };
}

/** En la misma zona que el área del equipo; los sectores empiezan en la esquina de la caja. */
export const orchestratedTerrain = (columns: number, rows: number, height: number): Terrain =>
  ({ name: "orquestado", box: sunken(arena(448, columns * SECTOR, height, rows * SECTOR), BASIN_DEPTH), ores: false });

/** Las paredes al terminar, según el mundo. */
export interface WallsData {
  /** Casillas de pared que no quedaron con piedra: hueco, mineral u otra cosa. */
  readonly open: readonly string[];
  /** Lo roto detrás de la superficie que quedó hueco. */
  readonly sealed?: readonly string[];
  /** Mineral que asoma en la pared de un piso ya cerrado: la veta se abrió desde el piso de abajo, donde ya no se alcanza. */
  readonly oreAbove?: readonly string[];
  /** Con `--prueba=paredes`: mineral que había que sacar y casillas de fluido que había que tapar y no lo están. */
  readonly mustBreak: readonly Vec3[];
  readonly unplugged: readonly string[];
  /** Lo que sueltan los minerales con lava pegada detrás: puede quemarse, uno por mineral. */
  readonly byLava?: readonly string[];
}

/** La rampa excavada: su trazado y, al terminar, lo que no quedó bien según el mundo. */
export interface RampData {
  readonly steps: readonly Vec3[];
  /** Casillas del trazado que no quedaron despejadas. */
  readonly blocked: readonly string[];
  /** Peldaños sin apoyo. */
  readonly unsupported: readonly string[];
  /** Con `--prueba=rampa-fluidos`: casillas con fluido, fuentes ni tapadas ni aisladas y dónde se puso lava. */
  readonly flooded?: readonly string[];
  readonly exposed?: readonly string[];
  readonly lava?: readonly Vec3[];
}

/** Lo que se extiende la lava desde su fuente: en horizontal, hacia abajo y lo que salta un objeto. */
const LAVA_REACH = { side: 4, down: 4, up: 1 };

/** Hasta dónde llega desde su sector lo que un worker pica en la pared. */
const WALL_REACH = 6;
/** Desde esta altura sobre el suelo del piso no se coge un objeto sin saltar. */
const LEDGE_HEIGHT = 2;
/** Objetos que pueden quedar enganchados en el canto de la pared sin invalidar la corrida. */
export const MAX_ON_LEDGE = 2;
/** Huecos de 1 bloque que se admiten detrás de la pared ya entera: se picaron por un ángulo desde el que no se puede tapar. */
export const MAX_SEALED = 2;
/** Mineral que se admite en la pared de un piso ya cerrado. */
export const MAX_ORE_ABOVE = 2;

export interface AssignmentRow {
  readonly id: number;
  readonly worker: string;
  readonly layer: number;
  readonly ix: number;
  readonly iz: number;
  readonly generation: number;
  readonly kind: "mine" | "verify";
  /** Milisegundos de reloj de pared; `to` es null si sigue abierta. */
  readonly from: number;
  readonly to: number | null;
  readonly end: "completed" | "stopped" | "expired" | null;
}

export interface SectorRow {
  readonly layer: number;
  readonly ix: number;
  readonly iz: number;
  readonly status: string;
  readonly reworkCount: number;
}

export interface OrchestratedData {
  readonly box: Box;
  readonly test: OrchestratedTest;
  /** Worker cuyo juego se mató, con `corte` o `relevo`. */
  readonly cutWorker: string | null;
  /** La interrupción pedida llegó a hacerse. */
  readonly interrupted: boolean;
  readonly projectStatus: string;
  readonly assignments: readonly AssignmentRow[];
  readonly sectors: readonly SectorRow[];
  readonly server: readonly ServerEvent[];
  /** Objetos soltados, en manos de los jugadores, en el suelo y desaparecidos, por tipo. */
  readonly drops: ItemCounts;
  readonly collected: ItemCounts;
  readonly ground: ItemCounts;
  readonly despawned: ItemCounts;
  /** Bloques que quedan en la caja según el mundo. */
  readonly left: number;
  readonly workers: readonly { readonly name: string; readonly ticks: readonly ClientTick[] }[];
  /** Null sin `--deposito`. */
  readonly storage?: StorageData | null;
  /** Null sin `--paredes`. */
  readonly walls?: WallsData | null;
  /** Null si la corrida no excava la rampa. */
  readonly ramp?: RampData | null;
  /** Null sin `--recambio`. */
  readonly picks?: PicksData | null;
  /** Null sin `--pociones` ni `--comida`. */
  readonly supplies?: SuppliesData | null;
  /** Null sin `--seguro`. */
  readonly safety?: SafetyData | null;
  /** Null sin `--mochilas`. */
  readonly backpacks?: BackpacksData | null;
  /** Con `--arranque` no hay ticks del cliente: lo que sale de ellos no se juzga. */
  readonly sinTicks?: boolean;
}

/**
 * El resumen de `bench-probe` de una corrida partida en dos por un reinicio del servidor. Lo que ocurre se suma; lo que
 * queda en el suelo es solo lo del final, porque lo de la primera parte sigue en el mundo. Edades y MSPT, lo peor.
 */
export function joinSummaries(first: PluginSummary, second: PluginSummary): PluginSummary {
  const sum = (a: ItemCounts = {}, b: ItemCounts = {}): ItemCounts => {
    const total: Record<string, number> = { ...a };
    for (const [type, count] of Object.entries(b)) total[type] = (total[type] ?? 0) + count;
    return total;
  };
  return {
    ...second,
    ticks: first.ticks + second.ticks,
    seconds: first.seconds + second.seconds,
    breaks: first.breaks + second.breaks,
    msptP95: Math.max(first.msptP95, second.msptP95),
    msptMax: Math.max(first.msptMax ?? 0, second.msptMax ?? 0),
    drops: sum(first.drops, second.drops),
    despawned: sum(first.despawned, second.despawned),
    burned: sum(first.burned, second.burned),
    deposited: sum(first.deposited, second.deposited),
  };
}

export interface OrchestratedMetrics extends SuppliesMetrics, SafetyMetrics {
  readonly valida: boolean;
  readonly motivos: string[];
  readonly segundos: number;
  readonly roturas: number;
  readonly bloquesPorSegundo: number;
  readonly restos: number;
  readonly fueraDelArea: number;
  readonly sinAsignacion: number;
  readonly pisoAdelantado: number;
  readonly asignaciones: number;
  readonly repasos: number;
  readonly retrabajos: number;
  readonly sinTerminar: number;
  /** Objetos enganchados en el canto de la pared, fuera del alcance del jugador (docs/11). */
  readonly enRepisa: number;
  /** Objetos que se llevó la lava puesta por la prueba. */
  readonly quemados: number;
  /** Los que el servidor vio arder junto a la lava puesta en la rampa. */
  readonly quemadosRampa: number;
  readonly encerrados: number;
  readonly mineralArriba: number;
  /** Bloques puestos en las paredes. */
  readonly colocados: number;
  /** Piedra destruida en la estación de lava. */
  readonly destruidas: number;
  /** Unidades que terminaron guardadas en bloques. */
  readonly compactados: number;
  /** Bloques de mineral que salieron sin romper: picados con Toque de seda. */
  readonly mineralEntero: number;
  /** Viajes al depósito. */
  readonly viajes: number | null;
  /** Veces que se guardó en las mochilas sin viajar. */
  readonly guardados: number | null;
  /** Picos cambiados en el cofre `tools`. */
  readonly cambiosDePico: number | null;
  /** El porcentaje del pico más gastado al terminar; null sin `--recambio`. */
  readonly durabilidadMinima: number | null;
  readonly workers: readonly { readonly nombre: string; readonly roturas: number; readonly paquetesPorSegundo: number | null; readonly segundosEsperando: number | null }[];
}

const inside = ({ min, max }: Box, [x, y, z]: readonly [number, number, number]): boolean =>
  x >= min.x && x <= max.x && y >= min.y && y <= max.y && z >= min.z && z <= max.z;

const sectorName = (s: { layer: number; ix: number; iz: number }) =>
  s.layer < 0 ? "rampa" : `piso ${s.layer + 1} sector ${s.ix},${s.iz}`;
const key = (s: { layer: number; ix: number; iz: number }) => `${s.layer}/${s.ix}/${s.iz}`;
const round = (value: number) => Number(value.toFixed(2));

/** `byLava`: lo que puede haber quemado la lava de las paredes, que no es cosa de la estación. */
function storageProblems(test: OrchestratedTest, { chests, registered, waited, stoneQuota, cobbleQuota, burned }: StorageData,
  byLava: readonly string[]): string[] {
  const station = stoneQuota !== undefined || cobbleQuota !== undefined;
  const motivos: string[] = [];
  const stored: Record<string, number> = {};
  for (const { category, items } of chests) {
    for (const [type, count] of Object.entries(items)) {
      stored[type] = (stored[type] ?? 0) + count;
      if (count > 0 && ROCK.has(type) !== (category === "stone")) motivos.push(`${type} en un cofre de ${category}`);
    }
  }
  for (const type of new Set([...Object.keys(stored), ...Object.keys(registered)])) {
    if ((stored[type] ?? 0) !== (registered[type] ?? 0)) {
      motivos.push(`${type}: el orquestador anotó ${registered[type] ?? 0} y en los cofres hay ${stored[type] ?? 0}`);
    }
  }
  const stoneStores = chests.filter((c) => c.category === "stone");
  const stone = stoneStores.map((c) => STONES.reduce((sum, type) => sum + (c.items[type] ?? 0), 0));
  // Con estación y los cofres llenos, la piedra va a la lava: ni llega a ellos ni se espera.
  const overflow = test === "cofres-llenos" && station;
  if (!overflow && stone.every((count) => count === 0)) motivos.push("no llegó piedra a los cofres");
  if (station) {
    for (const [type, count] of Object.entries(burned ?? {})) {
      if (!ROCK.has(type) && count > byLava.filter((item) => item === type).length) motivos.push(`se quemaron ${count} de ${type}`);
    }
    if (!STONES.some((type) => burned?.[type])) motivos.push("no se quemó nada");
    for (const [type, quota] of [[STONE, stoneQuota], [COBBLE, cobbleQuota]] as const) {
      // De un tipo sin cuota pedida solo se tira si llegó a la de por defecto.
      const required = quota ?? (burned?.[type] ? DEFAULT_QUOTA : undefined);
      const stored = stoneStores.reduce((sum, c) => sum + (c.items[type] ?? 0), 0);
      if (!overflow && required !== undefined && stored < required) {
        motivos.push(`${type} en los cofres (${stored}) no llega a la cuota de ${required}`);
      }
    }
  }
  // Las dos casillas libres del primero admiten dos montones.
  if (test === "correccion" && !((stone[0] ?? 0) > 0 && (stone[1] ?? 0) > 0)) motivos.push(`tras quitar el primer cofre no se usó el segundo (${stone.join(", ")})`);
  if (test === "cofre-lleno" && !((stone[1] ?? 0) > 0 && stone[0]! <= 128)) motivos.push(`no se pasó al segundo cofre de piedra (${stone.join(", ")})`);
  if (test === "cofres-llenos" && !overflow && !waited) motivos.push("ningún worker esperó con los cofres llenos");
  return motivos;
}

export function evaluateOrchestrated(data: OrchestratedData): OrchestratedMetrics {
  const { box, assignments, sectors } = data;
  const motivos: string[] = [];
  if (data.projectStatus !== "completed") motivos.push(`el proyecto quedó "${data.projectStatus}"`);
  if (interrupts(data.test) && !data.interrupted) motivos.push(`no se llegó a hacer la prueba "${data.test}"`);
  if (data.left > 0) motivos.push(`quedan ${data.left} bloques`);

  const unverified = sectors.filter((s) => s.status !== "verified");
  if (unverified.length > 0) motivos.push(`${unverified.length} sectores sin verificar (${sectorName(unverified[0]!)}: ${unverified[0]!.status})`);

  /** Cuándo quedó cerrado cada piso: la última entrega de repaso, si todos sus sectores están verificados. */
  const closed = new Map<number, number>();
  for (const layer of new Set(sectors.map((s) => s.layer))) {
    if (sectors.some((s) => s.layer === layer && s.status !== "verified")) continue;
    const ends = assignments.filter((a) => a.layer === layer && a.kind === "verify" && a.end === "completed").map((a) => a.to!);
    if (ends.length > 0) closed.set(layer, Math.max(...ends));
  }
  // Con rampa, antes del primer piso está el −1.
  const first = Math.min(...sectors.map((s) => s.layer), 0);
  const early = (layer: number, at: number) => layer > first && !(at >= (closed.get(layer - 1) ?? Infinity) - TOLERANCE_BEFORE_MS);
  const ramp = new Set(rampCells(data.ramp?.steps ?? []).map(cellKey));
  /** Quien tiene asignada la excavación de la rampa en ese momento. */
  const digsRamp = (event: ServerEvent): boolean => assignments.some((a) => a.layer < 0 && a.kind === "mine" && a.worker === event.player
    && event.ms! >= a.from - TOLERANCE_BEFORE_MS && event.ms! <= (a.to ?? Infinity) + TOLERANCE_AFTER_MS);

  const breaks = data.server.filter((e) => e.type === "break" && !e.cancelled);
  let outside = 0;
  let unassigned = 0;
  let ahead = 0;
  let firstUnassigned = "";
  /** Una casilla de fuera que toca a quien tiene asignado excavar un sector pegado a ella. */
  const wallOf = (event: ServerEvent): boolean => {
    const [x, y, z] = event.pos;
    return assignments.some((a) => {
      if (a.kind !== "mine" || a.layer < 0 || a.worker !== event.player || !(event.ms! >= a.from - TOLERANCE_BEFORE_MS)
        || !(event.ms! <= (a.to ?? Infinity) + TOLERANCE_AFTER_MS)) return false;
      const minX = box.min.x + a.ix * SECTOR;
      const minZ = box.min.z + a.iz * SECTOR;
      const bottom = Math.max(box.min.y, box.max.y - (a.layer + 1) * LAYER + 1);
      const away = Math.max(0, minX - x, x - (minX + SECTOR - 1)) + Math.max(0, minZ - z, z - (minZ + SECTOR - 1));
      return away <= WALL_REACH && y <= box.max.y && y >= (bottom === box.min.y ? bottom - 1 : bottom);
    });
  };
  /** Casillas de fuera ya rotas: ahí puede caer grava. */
  const dug = new Set<string>();
  for (const event of breaks) {
    if (!inside(box, event.pos)) {
      const at = event.pos.join(" ");
      if (ramp.has(at)) {
        if (!digsRamp(event) && unassigned++ === 0) firstUnassigned = `${event.player} en ${at} (rampa)`;
        continue;
      }
      const wanted = ORES.has(event.state!) || LOOSE.has(event.state!) && dug.has(at);
      if (data.walls && wanted && wallOf(event)) dug.add(at);
      else outside++;
      continue;
    }
    if (event.ms === undefined) throw new Error("bench-probe no anotó la hora de las roturas; ¿plugin antiguo?");
    const [x, y, z] = event.pos;
    const at = { layer: Math.floor((box.max.y - y) / LAYER), ix: Math.floor((x - box.min.x) / SECTOR), iz: Math.floor((z - box.min.z) / SECTOR) };
    // Un repaso solo mira: únicamente una asignación de excavar permite romper.
    const allowed = assignments.some((a) => a.kind === "mine" && a.worker === event.player && key(a) === key(at)
      && event.ms! >= a.from - TOLERANCE_BEFORE_MS && event.ms! <= (a.to ?? Infinity) + TOLERANCE_AFTER_MS);
    if (!allowed) {
      if (unassigned++ === 0) firstUnassigned = `${event.player} en ${event.pos.join(" ")} (${sectorName(at)})`;
    }
    if (early(at.layer, event.ms)) ahead++;
  }
  if (outside > 0) motivos.push(`${outside} roturas fuera del área`);

  const places = data.server.filter((e) => e.type === "place" && !e.cancelled);
  // En la rampa se pone piedra para apoyar un peldaño o tapar un fluido pegado a ella.
  const nearRamp = ([x, y, z]: readonly [number, number, number]): boolean => [[0, 0, 0], [1, 0, 0], [-1, 0, 0], [0, 1, 0], [0, -1, 0], [0, 0, 1], [0, 0, -1]]
    .some(([dx, dy, dz]) => ramp.has(`${x + dx!} ${y + dy!} ${z + dz!}`));
  const wrong = places.filter((e) => inside(box, e.pos) || !ROCK.has(e.state!)
    || !(data.walls && wallOf(e) || nearRamp(e.pos) && digsRamp(e)));
  if (wrong.length > 0) {
    motivos.push(`${wrong.length} bloques puestos donde no tocaba; el primero, ${wrong[0]!.state} en ${wrong[0]!.pos.join(" ")}`);
  }
  if (data.walls) {
    const { open, mustBreak, unplugged } = data.walls;
    if (open.length > 0) motivos.push(`${open.length} casillas de pared sin piedra; la primera, ${open[0]}`);
    const sealed = data.walls.sealed ?? [];
    if (sealed.length > MAX_SEALED) motivos.push(`${sealed.length} huecos encerrados tras la pared; el primero, ${sealed[0]}`);
    const above = data.walls.oreAbove ?? [];
    if (above.length > MAX_ORE_ABOVE) motivos.push(`${above.length} minerales en la pared de pisos ya cerrados; el primero, ${above[0]}`);
    if (unplugged.length > 0) motivos.push(`fluido sin tapar en ${unplugged.join(", ")}`);
    const missed = mustBreak.filter(({ x, y, z }) => !dug.has(`${x} ${y} ${z}`));
    if (missed.length > 0) {
      const { x, y, z } = missed[0]!;
      motivos.push(`${missed.length} minerales de la pared sin sacar; el primero, ${x} ${y} ${z}`);
    }
  }
  if (data.ramp) {
    const { blocked, unsupported, flooded = [], exposed = [] } = data.ramp;
    if (flooded.length > 0) motivos.push(`${flooded.length} casillas de la rampa con fluido; la primera, ${flooded[0]}`);
    if (exposed.length > 0) motivos.push(`${exposed.length} fuentes sin tapar ni aislar; la primera, ${exposed[0]}`);
    if (blocked.length > 0) motivos.push(`${blocked.length} casillas de la rampa sin despejar; la primera, ${blocked[0]}`);
    if (unsupported.length > 0) motivos.push(`${unsupported.length} peldaños sin apoyo; el primero, ${unsupported[0]}`);
  }
  // Si la rampa se entregó antes de matar el juego, el corte no la probó.
  if (data.test === "corte" && data.ramp && data.interrupted
    && !assignments.some((a) => a.layer < 0 && a.worker === data.cutWorker && a.end !== "completed")) {
    motivos.push("el corte no cayó durante la rampa");
  }
  if (unassigned > 0) motivos.push(`${unassigned} roturas sin asignación vigente; la primera, ${firstUnassigned}`);
  if (ahead > 0) motivos.push(`${ahead} roturas en un piso antes de cerrar el anterior`);
  for (const a of assignments.filter((a) => early(a.layer, a.from))) {
    motivos.push(`${a.worker} recibió el ${sectorName(a)} antes de cerrar el piso anterior`);
  }

  let extra = 0;
  for (const sector of sectors) {
    const own = assignments.filter((a) => key(a) === key(sector)).sort((a, b) => a.from - b.from);
    for (let i = 1; i < own.length; i++) {
      if (own[i]!.from < (own[i - 1]!.to ?? Infinity)) motivos.push(`${sectorName(sector)} en dos manos a la vez (${own[i - 1]!.worker} y ${own[i]!.worker})`);
    }
    for (const kind of ["mine", "verify"] as const) {
      const done = own.filter((a) => a.kind === kind && a.end === "completed").length;
      if (done !== 1) motivos.push(`${sectorName(sector)}: ${done} entregas de ${kind === "mine" ? "excavación" : "repaso"} en vez de 1`);
    }
    for (const a of own.filter((a) => a.end !== "completed")) {
      // Al matar un juego su plazo vence y el sector se reparte otra vez: una sola vez y solo el suyo.
      // Al morir suelta el sector sin terminar: lo mismo, también una sola vez.
      // Con el servidor apagado, igual.
      if ((data.test === "corte" || data.test === "relevo" || data.test === "muerte" || data.test === "reinicio") && a.worker === data.cutWorker && extra === 0) {
        extra++;
        // En el relevo, otro worker termina el sector a medias, entrando desde arriba.
        if (data.test === "relevo" && !own.some((b) => b.kind === "mine" && b.end === "completed" && b.worker !== data.cutWorker)) {
          motivos.push(`${sectorName(sector)}: nadie relevó a ${a.worker}`);
        }
      } else motivos.push(`reasignación inesperada: ${sectorName(sector)} de ${a.worker} acabó como "${a.end ?? "abierta"}"`);
    }
  }
  if (data.test === "relevo" && data.interrupted && extra === 0) motivos.push("no hubo relevo: ningún sector cambió de manos");
  const retrabajos = sectors.reduce((sum, s) => sum + s.reworkCount, 0);
  if (retrabajos > 0) motivos.push(`${retrabajos} repasos encontraron algo y obligaron a excavar otra vez`);

  const ledge = new Map<string, number>();
  if (data.walls) {
    for (const e of data.server) {
      // El mismo objeto, si la corrida dura más de 5 minutos, caduca donde estaba.
      if (e.type !== "ground" && e.type !== "despawn" || !inside(box, e.pos)) continue;
      const [x, y, z] = e.pos;
      const edge = x === box.min.x || x === box.max.x || z === box.min.z || z === box.max.z;
      const above = y - Math.max(box.min.y, box.max.y - (Math.floor((box.max.y - y) / LAYER) + 1) * LAYER + 1);
      if (edge && above >= LEDGE_HEIGHT) ledge.set(e.item!, (ledge.get(e.item!) ?? 0) + (e.amount ?? 1));
    }
  }
  const onLedge = [...ledge.values()].reduce((sum, n) => sum + n, 0);
  if (onLedge > MAX_ON_LEDGE) motivos.push(`${onLedge} objetos enganchados en el canto de la pared`);
  const destroyedOf = (type: string): number => ROCK.has(type) ? data.storage?.burned?.[type] ?? 0 : 0;
  const destroyed = STONES.reduce((sum, type) => sum + destroyedOf(type), 0);
  // Un bloque compactado no salió así del mundo: para el balance vale por sus unidades.
  const compacting = data.storage?.compacting === true;
  const unpack = (counts: ItemCounts) => compacting ? unpacked(counts) : counts;
  const [drops, inHand, ground, despawned] = [data.drops, data.collected, data.ground, data.despawned].map(unpack) as [ItemCounts, ItemCounts, ItemCounts, ItemCounts];
  const compacted = compacting ? Object.values(BLOCKS).reduce((sum, block) => sum + (data.collected[block] ?? 0) * PER_BLOCK, 0) : 0;
  let burned = 0;
  const byRamp = new Map<string, number>();
  for (const e of data.server) {
    if (e.type !== "burned") continue;
    const [x, y, z] = e.pos;
    const near = data.ramp?.lava?.some((l) => Math.abs(x - l.x) <= LAVA_REACH.side && Math.abs(z - l.z) <= LAVA_REACH.side
      && y >= l.y - LAVA_REACH.down && y <= l.y + LAVA_REACH.up);
    if (near) byRamp.set(e.item!, (byRamp.get(e.item!) ?? 0) + (e.amount ?? 1));
  }
  // Lo que quedó, o caducó, dentro de un hueco encerrado tras la pared: se tolera como el propio hueco.
  const hollow = new Set(data.walls?.sealed ?? []);
  const walledIn = new Map<string, number>();
  for (const e of data.server) {
    if (e.type !== "ground" && e.type !== "despawn" || !hollow.has(e.pos.join(" "))) continue;
    for (const [item, count] of Object.entries(unpack({ [e.item!]: e.amount ?? 1 }))) walledIn.set(item, (walledIn.get(item) ?? 0) + count);
  }
  for (const type of new Set([...Object.keys(drops), ...Object.keys(inHand)])) {
    const dropped = drops[type] ?? 0;
    // La piedra puesta en las paredes salió de lo recogido, cada tipo de lo suyo.
    // Y la tirada a la estación ya no está en ninguna parte.
    const placed = places.filter((e) => e.state === type).length;
    const collected = (inHand[type] ?? 0) + placed + destroyedOf(type) + (ledge.get(type) ?? 0) + (byRamp.get(type) ?? 0)
      + (walledIn.get(type) ?? 0);
    // Ni recogido, ni en el suelo, ni caducado: solo la lava lo explica, y solo donde la prueba la puso.
    const vanished = dropped - (inHand[type] ?? 0) - placed - (ground[type] ?? 0) - (despawned[type] ?? 0)
      - (byRamp.get(type) ?? 0);
    const allowed = data.walls?.byLava?.filter((item) => item === type).length ?? 0;
    if (vanished > 0 && vanished <= allowed && dropped - collected === vanished) {
      burned += vanished;
      continue;
    }
    if (dropped !== collected) motivos.push(`${type}: recogidos ${collected} de ${dropped} (suelo ${ground[type] ?? 0}, desaparecidos ${despawned[type] ?? 0})`);
  }

  // Una veta puede nacer en una casilla que ya se estaba picando como piedra, y sale entera con Toque de seda: se
  // toleran unas pocas. Con el pico mal elegido saldrían casi todas.
  const whole = Object.entries(data.drops).reduce((sum, [type, count]) => sum + (type.endsWith("_ore") ? count : 0), 0);
  const oresBroken = breaks.filter((e) => e.state?.endsWith("_ore")).length;
  if (whole > Math.max(2, oresBroken * 0.05)) motivos.push(`${whole} minerales enteros de ${oresBroken} picados: se usó Toque de seda`);

  const ticked = !data.sinTicks;
  if (data.storage) motivos.push(...storageProblems(data.test, data.storage, data.walls?.byLava ?? []));
  const noted = (match: (deposit: NonNullable<ClientTick["deposit"]>) => boolean): number =>
    data.workers.reduce((sum, w) => sum + w.ticks.filter((t) => t.deposit !== undefined && match(t.deposit)).length, 0);
  const viajes = ticked ? noted((d) => d.reason !== undefined) : null;
  const guardados = ticked ? noted((d) => d.packed !== undefined) : null;
  if (data.backpacks) {
    // Ir a por un pico no lo evita ninguna mochila.
    const avoidable = ticked ? noted((d) => d.reason !== undefined && d.reason !== "picos") : null;
    motivos.push(...backpackProblems(data.backpacks, data.workers.map((w) => w.name), avoidable, guardados,
      sectors.filter((s) => s.layer >= 0).length));
  }
  if (compacting) {
    // Cada tanda sacada de las mochilas puede dejar sus sueltos, igual que un viaje.
    const trips = viajes === null ? null : viajes + noted((d) => d.unpacked !== undefined);
    const stored = (item: string) => data.storage!.chests.reduce((sum, c) => sum + (c.items[item] ?? 0), 0);
    for (const material of Object.keys(BLOCKS)) {
      // En cada viaje solo puede quedar suelto lo que no llega a un bloque.
      if (trips !== null && stored(material) > (PER_BLOCK - 1) * trips) motivos.push(`${material}: ${stored(material)} sueltos en los cofres en ${trips} viajes`);
    }
    if (Object.values(BLOCKS).every((block) => stored(block) === 0)) motivos.push("no llegó ningún bloque compactado a los cofres");
  }

  const swaps = ticked ? data.workers.reduce((sum, w) => sum + w.ticks.reduce((n, t) => n + (t.deposit?.picks ?? 0), 0), 0) : null;
  if (data.picks) motivos.push(...pickProblems(data.picks, swaps));
  if (data.test === "sin-picos") {
    const waited = data.picks?.waited;
    if (!waited) motivos.push("ningún worker esperó sin picos");
    else {
      // La espera se ve algo después de empezar: desde ahí no puede romper nada.
      const during = breaks.filter((e) => e.player === waited.worker && e.ms! > waited.from + TOLERANCE_AFTER_MS && e.ms! < waited.to).length;
      if (during > 0) motivos.push(`${during} roturas de ${waited.worker} mientras esperaba sin picos`);
    }
  }

  const supplies = evaluateSupplies(data.supplies ?? null, data.workers, breaks);
  motivos.push(...supplies.motivos);
  const safety = evaluateSafety(data.test, data.safety ?? null, data.workers, breaks, assignments, TOLERANCE_AFTER_MS);
  motivos.push(...safety.motivos);

  const starts = assignments.map((a) => a.from);
  const times = breaks.map((e) => e.ms ?? 0);
  const seconds = starts.length && times.length ? (Math.max(...times) - Math.min(...starts)) / 1e3 : 0;
  return {
    valida: motivos.length === 0,
    motivos,
    segundos: round(seconds),
    roturas: breaks.length,
    bloquesPorSegundo: seconds > 0 ? round(breaks.length / seconds) : 0,
    restos: data.left,
    fueraDelArea: outside,
    sinAsignacion: unassigned,
    pisoAdelantado: ahead,
    asignaciones: assignments.length,
    repasos: assignments.filter((a) => a.kind === "verify").length,
    retrabajos,
    sinTerminar: assignments.filter((a) => a.end !== "completed").length,
    enRepisa: onLedge,
    quemados: burned,
    quemadosRampa: [...byRamp.values()].reduce((sum, n) => sum + n, 0),
    encerrados: data.walls?.sealed?.length ?? 0,
    mineralArriba: data.walls?.oreAbove?.length ?? 0,
    colocados: places.length,
    destruidas: destroyed,
    compactados: compacted,
    mineralEntero: whole,
    viajes,
    guardados,
    cambiosDePico: swaps,
    ...supplies.metrics,
    ...safety.metrics,
    durabilidadMinima: data.picks ? Math.min(...[...data.picks.held, ...data.picks.chest].map(durability)) : null,
    workers: data.workers.map(({ name, ticks }) => ({
      nombre: name,
      roturas: breaks.filter((e) => e.player === name).length,
      // Un tick son 50 ms; con el juego cerrado no hay ticks.
      paquetesPorSegundo: !ticked ? null : ticks.length ? round(ticks.reduce((sum, t) => sum + t.sent, 0) / (ticks.length / 20)) : 0,
      segundosEsperando: ticked ? round(ticks.filter((t) => t.state === "WAITING").length / 20) : null,
    })),
  };
}
