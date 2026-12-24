import type { ClientTick, ItemCounts, ServerEvent } from "./metrics.ts";
import type { Box, Vec3 } from "./terrain.ts";

/**
 * El depósito de las pruebas (docs/08-deposito.md): una rampa de peldaños tallada en la piedra junto al área, sin
 * escaleras de mano (el servidor real las prohíbe en las capas 1 a 3), y un cofre doble sin fondo en la superficie.
 */
export interface DepotSite {
  /** Se vacían a aire, ya preparado el terreno. */
  readonly carve: Box[];
  /** Comandos que colocan el cofre. */
  readonly setup: string[];
  /** La mitad del cofre que se abre y vacía, y dónde pararse para abrirlo. Es todo lo que el cliente sabe del sitio. */
  readonly chest: Vec3;
  readonly stand: Vec3;
  /** Casillas (x, z) fuera del área y abiertas hacia ella. */
  readonly openings: [number, number][];
}

/** Más alto que esto, la rampa se saldría de la franja. */
export const MAX_RAMP_HEIGHT = 10;

/**
 * La rampa va a lo largo de la pared norte, separada del área por un bloque: solo se comunican por una puerta de 1 de
 * ancho, así que los objetos sueltos no pueden quedar en los peldaños. De oeste a este: un rellano de 2 x 2 al nivel
 * del piso, un peldaño de un bloque por cada bloque de avance y la superficie, donde está el cofre.
 */
export function depotSite({ min, max }: Box): DepotSite {
  const height = max.y - min.y + 1;
  if (height > MAX_RAMP_HEIGHT) throw new Error(`La rampa admite hasta ${MAX_RAMP_HEIGHT} de alto`);
  const [near, far] = [min.z - 2, min.z - 3];
  const slice = (x: number, floor: number): Box => ({ min: { x, y: floor, z: far }, max: { x, y: max.y, z: near } });
  const door = min.x + 1;
  const surface = max.y + 1;
  const chestX = min.x + height + 3;
  const chest = { x: chestX, y: surface, z: near };
  return {
    carve: [
      { min: { x: door, y: min.y, z: min.z - 1 }, max: { x: door, y: min.y + 2, z: min.z - 1 } },
      slice(min.x, min.y), slice(door, min.y),
      // El último peldaño ya es la superficie: ahí no hay nada que tallar.
      ...Array.from({ length: height - 1 }, (_, i) => slice(door + i + 1, min.y + i + 1)),
    ],
    setup: [
      `setblock ${chestX} ${surface} ${near} minecraft:chest[facing=west,type=left]`,
      `setblock ${chestX} ${surface} ${far} minecraft:chest[facing=west,type=right]`,
    ],
    chest,
    stand: { x: chestX - 0.5, y: surface, z: near + 0.5 },
    openings: [[door, min.z - 1]],
  };
}

/** Un viaje al depósito, en segundos; null en lo que no llegó a ocurrir. */
export interface DepositTrip {
  readonly motivo: string;
  readonly libres: number;
  readonly ida: number | null;
  readonly traspaso: number | null;
  readonly vuelta: number | null;
  readonly montones: number | null;
  readonly paquetesPorSegundo: number | null;
}

export interface DepositData {
  readonly ticks: readonly ClientTick[];
  /** Eventos de `bench-probe`: lo recogido sale de los `pickup`. */
  readonly server: readonly ServerEvent[];
  /** Lo que el runner metió en el inventario antes de empezar. */
  readonly given: ItemCounts;
  /** Lo que queda al terminar y lo que recibió el cofre. */
  readonly inventory: ItemCounts;
  readonly deposited: ItemCounts;
  /** Sectores de la corrida: cada uno acaba con un viaje. */
  readonly sectors: number;
  /** La prueba exige un viaje por inventario lleno. */
  readonly full: boolean;
  /** Ticks escritos por el juego que se mató, si hubo corte. */
  readonly cutAt?: number;
}

export interface DepositMetrics {
  readonly viajes: DepositTrip[];
  readonly recogido: ItemCounts;
  readonly dado: ItemCounts;
  readonly entregado: ItemCounts;
  readonly inventario: ItemCounts;
}

export const PICK = "minecraft:netherite_pickaxe";
const STONE = "minecraft:cobblestone";
const STONE_RESERVE = 64;

const round = (value: number, digits = 2): number => Number(value.toFixed(digits));

/** Los viajes que cuentan los ticks: cada uno empieza en el tick anotado con su motivo. */
export function depositTrips(ticks: readonly ClientTick[], cutAt?: number): DepositTrip[] {
  const starts = ticks.flatMap((t, i) => t.deposit?.reason === undefined ? [] : [i]);
  return starts.map((start, n): DepositTrip => {
    // Un viaje no pasa del comienzo del siguiente ni del corte del juego.
    const limit = Math.min(starts[n + 1] ?? ticks.length, cutAt !== undefined && start < cutAt ? cutAt : ticks.length);
    const next = (from: number | null, match: (t: ClientTick) => boolean): number | null => {
      if (from === null) return null;
      for (let i = from; i < limit; i++) if (match(ticks[i]!)) return i;
      return null;
    };
    const seconds = (a: number | null, b: number | null) => a === null || b === null ? null : round((ticks[b]!.tNanos - ticks[a]!.tNanos) / 1e9);
    const arrived = next(start, (t) => t.state === "DEPOSITING");
    const done = next(arrived, (t) => t.deposit?.stacks !== undefined);
    const leaving = next(done === null ? null : done + 1, (t) => t.state === "NAVIGATING");
    const back = next(leaving, (t) => t.state !== "NAVIGATING");
    const end = back ?? done;
    const total = seconds(start, end);
    return {
      motivo: ticks[start]!.deposit!.reason!,
      libres: ticks[start]!.deposit!.free!,
      ida: seconds(start, arrived),
      traspaso: seconds(arrived, done),
      vuelta: seconds(done, back),
      montones: done === null ? null : ticks[done]!.deposit!.stacks!,
      paquetesPorSegundo: total ? round(ticks.slice(start + 1, end! + 1).reduce((sum, t) => sum + t.sent, 0) / total, 1) : null,
    };
  });
}

export function evaluateDeposit(data: DepositData): { readonly deposito: DepositMetrics; readonly motivos: string[] } {
  const { given, inventory, deposited } = data;
  const picked: Record<string, number> = {};
  for (const event of data.server) {
    if (event.type === "pickup") picked[event.item!] = (picked[event.item!] ?? 0) + event.amount!;
  }
  const reasons: string[] = [];
  const types = new Set([picked, given, inventory, deposited].flatMap((counts) => Object.keys(counts)));
  types.delete(PICK);
  for (const type of [...types].sort()) {
    const had = (picked[type] ?? 0) + (given[type] ?? 0);
    const has = (deposited[type] ?? 0) + (inventory[type] ?? 0);
    if (had !== has) reasons.push(`${type}: entregado + inventario = ${has}, recogido + dado = ${had}`);
  }
  const reserve = Math.min(STONE_RESERVE, (picked[STONE] ?? 0) + (given[STONE] ?? 0));
  if ((inventory[STONE] ?? 0) < reserve) reasons.push(`quedan ${inventory[STONE] ?? 0} de piedra de reserva, de ${reserve}`);
  if (inventory[PICK] !== 1) reasons.push("falta el pico");

  const trips = depositTrips(data.ticks, data.cutAt);
  const completed = trips.filter((t) => t.montones !== null);
  const bySector = completed.filter((t) => t.motivo === "sector").length;
  if (bySector < data.sectors) reasons.push(`solo ${bySector} viajes de fin de sector completos, de ${data.sectors}`);
  if (data.full && !completed.some((t) => t.motivo === "lleno")) reasons.push("no hubo un viaje por inventario lleno");
  // El que corta el juego queda a medias; cualquier otro debe terminar e irse.
  const expected = data.cutAt === undefined ? 0 : 1;
  const unfinished = trips.filter((t) => t.montones === null).length;
  if (unfinished > expected) reasons.push(`${unfinished} viajes sin terminar`);
  return { deposito: { viajes: trips, recogido: picked, dado: given, entregado: deposited, inventario: inventory }, motivos: reasons };
}

/** Lo recogido del suelo según el inventario y el cofre, sin lo que dio el runner: lo que se compara con lo soltado. */
export function collectedFrom(inventory: ItemCounts, deposited: ItemCounts, given: ItemCounts): ItemCounts {
  const types = new Set([inventory, deposited, given].flatMap((counts) => Object.keys(counts)));
  types.delete(PICK);
  return Object.fromEntries([...types]
    .map((type) => [type, (inventory[type] ?? 0) + (deposited[type] ?? 0) - (given[type] ?? 0)] as const)
    .filter(([, n]) => n !== 0));
}
