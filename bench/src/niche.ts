/**
 * El depósito de `bench:orq` (docs/08-deposito.md): un nicho en la pared norte, fuera del área y al nivel del piso,
 * comunicado con el sector 0,0 por una puerta de 3 de ancho y 3 de alto. Los cofres son dobles, en una fila contra el
 * fondo: primero los de piedra y después los de valiosos.
 */
import type { Box, Vec3 } from "./terrain.ts";

export const MAX_CHESTS = 3;
/** Con qué se llena un cofre: no sale de excavar, así que no entra en el recuento. */
export const FILLER = "minecraft:dirt";
const HALF_SLOTS = 27;

export interface NicheChest {
  readonly category: "stone" | "valuables";
  /** Las dos mitades; la primera es la que abre el worker. */
  readonly halves: readonly [Vec3, Vec3];
  readonly stand: Vec3;
}

export interface Niche {
  /** Se vacían a aire con el terreno ya preparado. */
  readonly carve: readonly Box[];
  /** Comandos que colocan los cofres. */
  readonly setup: readonly string[];
  readonly chests: readonly NicheChest[];
}

export function nicheSite({ min }: Box, perCategory: number): Niche {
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
  return {
    carve: [carve(min.x + width - 1, back, min.z - 2), carve(min.x + 2, min.z - 1, min.z - 1)],
    // Mirando al sur, la mitad oeste es la `right` y la este la `left`.
    setup: chests.flatMap(({ halves }) => halves.map((p, side) =>
      `setblock ${p.x} ${p.y} ${p.z} minecraft:chest[facing=south,type=${side === 0 ? "right" : "left"}]`)),
    chests,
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
