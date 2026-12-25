/**
 * La rampa al fondo en `bench:orq` (docs/08). El trazado lo da el orquestador en la configuración: aquí solo se
 * derivan sus casillas y el nicho de los cofres al final. El nicho solo está resuelto para la rampa por el norte.
 */
import { LAVA_GAP, lavaStation, MAX_CHESTS, type Niche, type NicheChest } from "./niche.ts";
import type { Box, Vec3 } from "./terrain.ts";

/** Casillas que se despejan en cada peldaño. */
const HEIGHT = 3;

export const cellKey = ({ x, y, z }: Vec3): string => `${x} ${y} ${z}`;

export const rampCells = (steps: readonly Vec3[]): Vec3[] =>
  steps.flatMap((s) => Array.from({ length: HEIGHT }, (_, up) => ({ x: s.x, y: s.y + up, z: s.z })));

export const rampSupports = (steps: readonly Vec3[]): Vec3[] => steps.map((s) => ({ ...s, y: s.y - 1 }));

/** Una caja por peldaño, con su apoyo: accesos en los que la pared no se toca. */
export const rampBoxes = (steps: readonly Vec3[]): Box[] =>
  steps.map((s) => ({ min: { ...s, y: s.y - 1 }, max: { ...s, y: s.y + HEIGHT - 1 } }));

/** Como `nicheSite`, pero al final de la rampa y hacia fuera de ella, a la altura de su último peldaño. */
export function rampNiche({ min, max }: Box, steps: readonly Vec3[], perCategory: number, burning = false): Niche {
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
  return {
    carve,
    setup: [...chests.flatMap(({ halves }) => halves.map((p, side) =>
      `setblock ${p.x} ${p.y} ${p.z} minecraft:chest[facing=south,type=${side === 0 ? "right" : "left"}]`)), ...lava?.setup ?? []],
    chests,
    ...lava && { lava: lava.station },
  };
}
