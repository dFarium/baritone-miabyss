/**
 * Las paredes en `bench:orq` (docs/11-paredes.md): qué casillas son pared del área y qué se les pone para probarlas.
 */
import type { Box, Vec3 } from "./terrain.ts";

/** Lo que el worker saca de una pared; la misma lista que `Ores` del mod. */
export const ORES: ReadonlySet<string> = new Set([
  ...["coal", "iron", "copper", "gold", "redstone", "emerald", "lapis", "diamond"].flatMap((m) => [`${m}_ore`, `deepslate_${m}_ore`]),
  "nether_gold_ore", "nether_quartz_ore", "ancient_debris", "raw_iron_block", "raw_copper_block", "raw_gold_block",
].map((name) => `minecraft:${name}`));
/** Cae por su peso: solo se pica si ha caído en un hueco. */
export const LOOSE: ReadonlySet<string> = new Set(["gravel", "sand", "red_sand"].map((name) => `minecraft:${name}`));

export const inBox = ({ min, max }: Box, { x, y, z }: Vec3): boolean =>
  x >= min.x && x <= max.x && y >= min.y && y <= max.y && z >= min.z && z <= max.z;

/** La capa pegada por fuera a las cuatro caras y el suelo, sin los accesos. El techo no. */
export function wallCells({ min, max }: Box, openings: readonly Box[] = []): Vec3[] {
  const cells: Vec3[] = [];
  for (let y = min.y; y <= max.y; y++) {
    for (let z = min.z; z <= max.z; z++) cells.push({ x: min.x - 1, y, z }, { x: max.x + 1, y, z });
    for (let x = min.x; x <= max.x; x++) cells.push({ x, y, z: min.z - 1 }, { x, y, z: max.z + 1 });
  }
  for (let x = min.x; x <= max.x; x++) {
    for (let z = min.z; z <= max.z; z++) cells.push({ x, y: min.y - 1, z });
  }
  return cells.filter((cell) => !openings.some((opening) => inBox(opening, cell)));
}

export interface WallsSite {
  /** Comandos que ponen los minerales, la grava y los fluidos, con el terreno ya preparado. */
  readonly setup: readonly string[];
  /** Mineral que se alcanza: tiene que acabar roto. */
  readonly mustBreak: readonly Vec3[];
  /** Donde estaban el agua y la lava: tienen que acabar tapados con piedra. */
  readonly plugged: readonly Vec3[];
  /** Lo que suelta el mineral que tapa la lava. */
  readonly byLava: readonly string[];
}

/** Un caso de cada del diseño sobre un sector de 16 x 16 y 5 de alto. */
export function wallsSite({ min, max }: Box): WallsSite {
  const at = (x: number, y: number, z: number): Vec3 => ({ x, y: min.y + y, z: min.z + z });
  const west = min.x - 1;
  const east = max.x + 1;
  const north = min.z - 1;
  const south = max.z + 1;
  const setup: string[] = [];
  const put = (p: Vec3, block: string): Vec3 => {
    setup.push(`setblock ${p.x} ${p.y} ${p.z} minecraft:${block}`);
    return p;
  };
  const lone = [
    put(at(west, 1, 8), "coal_ore"),
    put(at(east, 2, 5), "iron_ore"),
    // Lejos del nicho del depósito, que ocupa el oeste de la pared norte.
    put({ x: min.x + 13, y: min.y + 1, z: north }, "gold_ore"),
    put({ x: min.x + 5, y: min.y + 3, z: south }, "copper_ore"),
    put(at(min.x + 7, -1, 8), "diamond_ore"),
  ];
  const vein = [0, 1, 2].map((i) => put(at(west - i, 1, 3), "iron_ore"));
  // Ocho hacia dentro: los tres primeros seguro que se alcanzan; los últimos, no.
  const deep = Array.from({ length: 8 }, (_, i) => put(at(east + i, 1, 11), "coal_ore"));
  const gravel = put(at(west, 1, 12), "iron_ore");
  put(at(west, 2, 12), "gravel");
  const wet = put(at(east, 1, 2), "coal_ore");
  const water = put(at(east + 1, 1, 2), "water");
  const hot = put({ x: min.x + 9, y: min.y + 1, z: south }, "iron_ore");
  const lava = put({ x: min.x + 9, y: min.y + 1, z: south + 1 }, "lava");
  return { setup, mustBreak: [...lone, ...vein, ...deep.slice(0, 3), gravel, wet, hot], plugged: [water, lava], byLava: ["minecraft:raw_iron"] };
}
