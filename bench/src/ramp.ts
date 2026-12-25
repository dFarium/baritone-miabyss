/**
 * La rampa al fondo en `bench:orq` (docs/08). El trazado lo da el orquestador en la configuración: aquí solo se
 * derivan sus casillas y el nicho de los cofres al final. El nicho solo está resuelto para la rampa por el norte.
 */
import { LAVA_GAP, lavaStation, MAX_CHESTS, workbenchSetup, lid, supplyChests, toolChestSetup, type Consumables, type ToolChest, type Niche, type NicheChest,
  type Workbench } from "./niche.ts";
import type { Box, Vec3 } from "./terrain.ts";
import { inBox } from "./walls.ts";

/** Casillas que se despejan en cada peldaño. */
const HEIGHT = 3;

export const cellKey = ({ x, y, z }: Vec3): string => `${x} ${y} ${z}`;

export const rampCells = (steps: readonly Vec3[]): Vec3[] =>
  steps.flatMap((s) => Array.from({ length: HEIGHT }, (_, up) => ({ x: s.x, y: s.y + up, z: s.z })));

export const rampSupports = (steps: readonly Vec3[]): Vec3[] => steps.map((s) => ({ ...s, y: s.y - 1 }));

/** Una caja por peldaño, con su apoyo: accesos en los que la pared no se toca. */
export const rampBoxes = (steps: readonly Vec3[]): Box[] =>
  steps.map((s) => ({ min: { ...s, y: s.y - 1 }, max: { ...s, y: s.y + HEIGHT - 1 } }));

/** Peldaños con cada caso de `--prueba=rampa-fluidos`: desde el cuarto, para tener piedra y roca a los lados, y de tres en tres. */
const FLUID_CASES = [
  { name: "apoyo", step: 3, up: -1, outward: false, block: "air" },
  { name: "agua al lado", step: 6, up: 1, outward: true, block: "water" },
  { name: "agua encima", step: 9, up: HEIGHT, outward: false, block: "water" },
  { name: "lava al lado", step: 12, up: 1, outward: true, block: "lava" },
  { name: "lava encima", step: 15, up: HEIGHT, outward: false, block: "lava" },
] as const;
/** Alto mínimo para que quepan todos: un peldaño por nivel. */
export const RAMP_FLUIDS_MIN_HEIGHT = Math.max(...FLUID_CASES.map((c) => c.step)) + 1;

export interface RampFluids {
  readonly setup: readonly string[];
  /** Donde se pone agua o lava. */
  readonly sources: readonly Vec3[];
  readonly lava: readonly Vec3[];
}

/** Las fuentes y el apoyo que falta, en roca pegada al trazado; `carve` es lo que ocupa el nicho. */
export function rampFluids(area: Box, steps: readonly Vec3[], carve: readonly Box[] = []): RampFluids {
  if (steps.length < RAMP_FLUIDS_MIN_HEIGHT) {
    throw new Error(`--prueba=rampa-fluidos necesita --alto=${RAMP_FLUIDS_MIN_HEIGHT} o más (la rampa tiene ${steps.length} peldaños)`);
  }
  const cells = new Set(rampCells(steps).map(cellKey));
  const supports = new Set(rampSupports(steps).map(cellKey));
  const placed = FLUID_CASES.map(({ name, step, up, outward, block }) => {
    const s = steps[step]!;
    // Hacia fuera del área: el lado contrario es la roca que se excavará después.
    const out = (at: number, min: number, max: number) => !outward ? 0 : at < min ? -1 : at > max ? 1 : 0;
    const pos = { x: s.x + out(s.x, area.min.x, area.max.x), y: s.y + up, z: s.z + out(s.z, area.min.z, area.max.z) };
    const taken = cells.has(cellKey(pos)) || inBox(area, pos) || carve.some((part) => inBox(part, pos))
      || up >= 0 && supports.has(cellKey(pos));
    if (taken) throw new Error(`El caso "${name}" cae en una casilla ocupada (${cellKey(pos)})`);
    return { pos, block };
  });
  const fluids = placed.filter((c) => c.block !== "air");
  return {
    setup: placed.map(({ pos, block }) => `setblock ${cellKey(pos)} minecraft:${block}`),
    sources: fluids.map((c) => c.pos),
    lava: fluids.filter((c) => c.block === "lava").map((c) => c.pos),
  };
}

/** Como `nicheSite`, pero al final de la rampa y hacia fuera de ella, a la altura de su último peldaño. */
export function rampNiche({ min, max }: Box, steps: readonly Vec3[], perCategory: number, burning = false, crafting = false, spares = false,
  consumables: Consumables = []): Niche {
  if (!Number.isInteger(perCategory) || perCategory < 1 || perCategory > MAX_CHESTS) {
    throw new Error(`--deposito debe estar entre 1 y ${MAX_CHESTS}`);
  }
  const end = steps.at(-1)!;
  if (end.z !== min.z - 1 && end.z !== min.z - 2) throw new Error("El nicho de la rampa solo está resuelto por el norte");
  const width = 4 * perCategory;
  const x0 = Math.max(min.x, Math.min(end.x - Math.floor(width / 2), max.x - width + 1));
  const back = min.z - 5;
  const at = (x: number, z: number): Vec3 => ({ x, y: end.y, z });
  const room = (x1: number, x2: number, z1: number, z2: number): Box => ({ min: at(x1, z1), max: { x: x2, y: end.y + HEIGHT - 1, z: z2 } });
  const carve = [room(x0, x0 + width - 1, back, min.z - 3)];
  // Desde la primera fila hay que atravesar la segunda.
  if (end.z === min.z - 1) carve.push(room(end.x, end.x, min.z - 2, min.z - 2));
  // La estación, pasado el último cofre por el este; si se sale del lado del área, por el oeste.
  let lava: ReturnType<typeof lavaStation> | null = null;
  if (burning) {
    const east = x0 + width - 1 + LAVA_GAP;
    const west = x0 - LAVA_GAP;
    if (east <= max.x) lava = lavaStation(east, end.y, back, min.z - 3, x0 + width, east - 1);
    else if (west >= min.x) lava = lavaStation(west, end.y, back, min.z - 3, west + 1, x0 - 1);
    else throw new Error("La estación de lava no cabe junto a los cofres: usa menos cofres o más sectores en X");
    carve.push(...lava.carve);
  }
  const supports = rampSupports(steps);
  const broken = supports.find((s) => carve.some(({ min: a, max: b }) =>
    s.x >= a.x && s.x <= b.x && s.y >= a.y && s.y <= b.y && s.z >= a.z && s.z <= b.z));
  if (broken) throw new Error(`El nicho quitaría el apoyo de un peldaño (${cellKey(broken)}): usa otro --alto`);
  const chests = Array.from({ length: 2 * perCategory }, (_, i): NicheChest => ({
    category: i < perCategory ? "stone" : "valuables",
    halves: [at(x0 + 2 * i, back), at(x0 + 2 * i + 1, back)],
    stand: at(x0 + 2 * i, back + 1),
  }));
  // La mesa, empotrada en una pared lateral de la sala: la contraria a la lava, y si la ocupa la rampa, la otra.
  let table: Workbench | null = null;
  if (crafting) {
    const taken = new Set([...rampCells(steps), ...supports].map(cellKey));
    const sides = [{ chest: at(x0 - 1, min.z - 3), stand: at(x0, min.z - 3) }, { chest: at(x0 + width, min.z - 3), stand: at(x0 + width - 1, min.z - 3) }];
    if (lava && lava.station.chest.x < x0) sides.reverse();
    table = sides.find(({ chest }) => !taken.has(cellKey(chest)) && !carve.some((part) => inBox(part, chest))
      && !(lava && Math.max(Math.abs(chest.x - lava.station.chest.x), Math.abs(chest.z - lava.station.chest.z)) < LAVA_GAP)) ?? null;
    if (!table) throw new Error("La mesa de trabajo no cabe junto a los cofres: usa menos cofres u otro --alto");
  }
  // El cofre de picos, igual: en una pared lateral, una fila más al fondo que la mesa.
  let tools: ToolChest | null = null;
  if (spares) {
    const taken = new Set([...rampCells(steps), ...supports].map(cellKey));
    const sides = [{ chest: at(x0 - 1, min.z - 4), stand: at(x0, min.z - 4) }, { chest: at(x0 + width, min.z - 4), stand: at(x0 + width - 1, min.z - 4) }];
    if (lava && lava.station.chest.x < x0) sides.reverse();
    tools = sides.find(({ chest }) => [chest, { ...chest, y: chest.y + 1 }].every((cell) => !taken.has(cellKey(cell)) && !carve.some((part) => inBox(part, cell)))
      && !(lava && Math.max(Math.abs(chest.x - lava.station.chest.x), Math.abs(chest.z - lava.station.chest.z)) < LAVA_GAP)) ?? null;
    if (!tools) throw new Error("El cofre de picos no cabe junto a los cofres: usa menos cofres u otro --alto");
    carve.push(lid(tools));
  }
  const occupied = new Set([...rampCells(steps), ...supports].map(cellKey));
  const supplies = supplyChests(consumables, [min.z - 4, min.z - 3].flatMap((z) => [
    { chest: at(x0 - 1, z), stand: at(x0, z) }, { chest: at(x0 + width, z), stand: at(x0 + width - 1, z) },
  ]), ({ chest }) => [table?.chest, tools?.chest].every((used) => !used || cellKey(used) !== cellKey(chest))
    && [chest, { ...chest, y: chest.y + 1 }].every((cell) => !occupied.has(cellKey(cell)) && !carve.some((part) => inBox(part, cell)))
    && !(lava && Math.max(Math.abs(chest.x - lava.station.chest.x), Math.abs(chest.z - lava.station.chest.z)) < LAVA_GAP));
  carve.push(...supplies.placed.map(lid));
  return {
    carve,
    setup: [...table ? [workbenchSetup(table)] : [], ...tools ? [toolChestSetup(tools)] : [], ...supplies.placed.map(toolChestSetup),
      ...chests.flatMap(({ halves }) => halves.map((p, side) =>
        `setblock ${p.x} ${p.y} ${p.z} minecraft:chest[facing=south,type=${side === 0 ? "right" : "left"}]`)), ...lava?.setup ?? []],
    chests,
    ...lava && { lava: lava.station },
    ...table && { table },
    ...supplies.potions && { potions: supplies.potions },
    ...supplies.food && { food: supplies.food },
    ...tools && { tools },
  };
}
