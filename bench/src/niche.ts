/**
 * El depósito de `bench:orq` (docs/08-deposito.md): un nicho en la pared norte, fuera del área y al nivel del piso,
 * comunicado con el sector 0,0 por una puerta de 3 de ancho y 3 de alto. Los cofres son dobles, en una fila contra el
 * fondo: primero los de piedra y después los de valiosos. Con cuota, al este va además la estación de lava; con
 * compactado, una mesa de trabajo empotrada en la pared del oeste.
 */
import type { Box, Vec3 } from "./terrain.ts";

export const MAX_CHESTS = 3;
/** Con qué se llena un cofre: no sale de excavar, así que no entra en el recuento. */
export const FILLER = "minecraft:dirt";
const HALF_SLOTS = 27;
/** Casillas entre la lava y la mitad de cofre más cercana: la lava prende la madera hasta a 3. */
export const LAVA_GAP = 4;

export interface NicheChest {
  readonly category: "stone" | "valuables";
  /** Las dos mitades; la primera es la que abre el worker. */
  readonly halves: readonly [Vec3, Vec3];
  readonly stand: Vec3;
}

/** La estación de lava (docs/08): la lava, un bloque de 1 de alto delante y la casilla donde pararse delante de él. */
export interface Station {
  /** La casilla de la lava; en la configuración es el `chest`. */
  readonly chest: Vec3;
  readonly block: Vec3;
  readonly stand: Vec3;
}

/** La mesa de trabajo donde se compacta (docs/14) y la casilla donde pararse a su lado. */
export interface Workbench {
  /** La casilla de la mesa; en la configuración es el `chest`. */
  readonly chest: Vec3;
  readonly stand: Vec3;
}

/** El cofre sencillo con picos de recambio (docs/14), empotrado en una pared lateral, y dónde pararse. */
export interface ToolChest {
  /** La casilla del cofre; en la configuración es el `chest`. */
  readonly chest: Vec3;
  readonly stand: Vec3;
}

export const toolChestSetup = ({ chest: { x, y, z }, stand }: ToolChest): string =>
  `setblock ${x} ${y} ${z} minecraft:chest[facing=${stand.x > x ? "east" : "west"}]`;

/** Encima tiene que haber aire: si no, no se abre. */
export const lid = ({ chest: { x, y, z } }: ToolChest): Box => ({ min: { x, y: y + 1, z }, max: { x, y: y + 1, z } });

export const workbenchSetup = ({ chest: { x, y, z } }: Workbench): string => `setblock ${x} ${y} ${z} minecraft:crafting_table`;

export interface Niche {
  /** Se vacían a aire con el terreno ya preparado. */
  readonly carve: readonly Box[];
  /** Comandos que colocan los cofres. */
  readonly setup: readonly string[];
  readonly chests: readonly NicheChest[];
  readonly lava?: Station;
  readonly table?: Workbench;
  readonly tools?: ToolChest;
  /** Cofres sencillos como el de picos. */
  readonly potions?: ToolChest;
  readonly food?: ToolChest;
}

export type Consumables = readonly ("potions" | "food")[];

/** Un cofre sencillo por categoría pedida, en las casillas de pared que sirvan, en orden. */
export function supplyChests(wanted: Consumables, candidates: readonly ToolChest[], usable: (chest: ToolChest) => boolean): {
  readonly potions?: ToolChest; readonly food?: ToolChest; readonly placed: readonly ToolChest[];
} {
  const free = candidates.filter(usable);
  if (free.length < wanted.length) throw new Error("Los cofres de pociones y comida no caben: quita --cuota, --compactar o --recambio");
  const placed = free.slice(0, wanted.length);
  return { ...Object.fromEntries(wanted.map((category, i) => [category, placed[i]!])), placed };
}

/**
 * La estación en la columna `x`, con la lava en la fila de los cofres. Se talla su columna y, entre ella y la sala
 * (`from`..`to`), solo las filas de paso: a los lados de la lava y detrás queda roca. La lava se pone lo último.
 */
export function lavaStation(x: number, y: number, back: number, front: number, from: number, to: number): {
  readonly station: Station; readonly carve: readonly Box[]; readonly setup: readonly string[];
} {
  const at = (px: number, z: number): Vec3 => ({ x: px, y, z });
  const box = (x1: number, x2: number, z1: number, z2: number): Box => ({ min: at(x1, z1), max: { x: x2, y: y + 2, z: z2 } });
  const station: Station = { chest: at(x, back), block: at(x, back + 1), stand: at(x, back + 2) };
  return {
    station,
    carve: [box(x, x, back, front), ...from <= to ? [box(from, to, back + 1, front)] : []],
    setup: [
      `setblock ${x} ${y} ${back + 1} minecraft:stone`,
      `setblock ${x} ${y} ${back} minecraft:lava`,
    ],
  };
}

export function nicheSite({ min }: Box, perCategory: number, burning = false, crafting = false, spares = false,
  consumables: Consumables = []): Niche {
  if (!Number.isInteger(perCategory) || perCategory < 1 || perCategory > MAX_CHESTS) {
    throw new Error(`--deposito debe estar entre 1 y ${MAX_CHESTS}`);
  }
  const width = Math.max(3, 4 * perCategory);
  const at = (x: number, z: number): Vec3 => ({ x, y: min.y, z });
  const carve = (x: number, z1: number, z2: number): Box => ({ min: at(min.x, z1), max: { x, y: min.y + 2, z: z2 } });
  const back = min.z - 4;
  const chests = Array.from({ length: 2 * perCategory }, (_, i): NicheChest => ({
    category: i < perCategory ? "stone" : "valuables",
    halves: [at(min.x + 2 * i, back), at(min.x + 2 * i + 1, back)],
    stand: at(min.x + 2 * i, back + 1),
  }));
  const lavaX = chests.at(-1)!.halves[1].x + LAVA_GAP;
  const lava = burning ? lavaStation(lavaX, min.y, back, min.z - 2, min.x + width, lavaX - 1) : null;
  // En la pared y no en la sala: así no estorba el paso. La lava queda al otro extremo, a más de LAVA_GAP.
  const table = crafting ? { chest: at(min.x - 1, min.z - 2), stand: at(min.x, min.z - 2) } : null;
  // Junto a la mesa, también en la pared del oeste.
  const tools = spares ? { chest: at(min.x - 1, min.z - 3), stand: at(min.x, min.z - 3) } : null;
  // En las paredes laterales que queden; con estación, la del este está abierta.
  const supplies = supplyChests(consumables, [
    ...[min.z - 2, min.z - 3].map((z) => ({ chest: at(min.x - 1, z), stand: at(min.x, z) })),
    ...lava ? [] : [min.z - 2, min.z - 3].map((z) => ({ chest: at(min.x + width, z), stand: at(min.x + width - 1, z) })),
    // Con todo a la vez: el rincón del fondo, que se alcanza por encima del cofre vecino, y encima de la mesa.
    { chest: at(min.x - 1, back), stand: at(min.x, min.z - 3) },
    ...table ? [{ chest: { ...table.chest, y: min.y + 1 }, stand: table.stand }] : [],
  ], ({ chest }) => [table?.chest, tools?.chest].every((used) => !used || used.x !== chest.x || used.y !== chest.y || used.z !== chest.z));
  return {
    carve: [carve(min.x + width - 1, back, min.z - 2), carve(min.x + 2, min.z - 1, min.z - 1), ...lava?.carve ?? [],
      ...tools ? [lid(tools)] : [], ...supplies.placed.map(lid)],
    // Mirando al sur, la mitad oeste es la `right` y la este la `left`.
    setup: [...table ? [workbenchSetup(table)] : [], ...tools ? [toolChestSetup(tools)] : [], ...supplies.placed.map(toolChestSetup),
      ...chests.flatMap(({ halves }) => halves.map((p, side) =>
        `setblock ${p.x} ${p.y} ${p.z} minecraft:chest[facing=south,type=${side === 0 ? "right" : "left"}]`)), ...lava?.setup ?? []],
    chests,
    ...lava && { lava: lava.station },
    ...table && { table },
    ...tools && { tools },
    ...supplies.potions && { potions: supplies.potions },
    ...supplies.food && { food: supplies.food },
  };
}

/** Llena el cofre con relleno dejando `free` casillas. */
export function fillerCommands({ halves }: NicheChest, free = 0): string[] {
  return Array.from({ length: 2 * HALF_SLOTS - free }, (_, slot) => {
    const { x, y, z } = halves[Math.floor(slot / HALF_SLOTS)]!;
    return `item replace block ${x} ${y} ${z} container.${slot % HALF_SLOTS} with ${FILLER} 64`;
  });
}

export const emptyCommands = ({ halves }: NicheChest): string[] =>
  halves.map(({ x, y, z }) => `data modify block ${x} ${y} ${z} Items set value []`);

/** Un comando por mitad; cada respuesta es "Test passed. Count: N" o "Test failed". */
export const countCommands = ({ halves }: NicheChest, item: string): string[] =>
  halves.map(({ x, y, z }) => `execute if items block ${x} ${y} ${z} container.* ${item}`);
