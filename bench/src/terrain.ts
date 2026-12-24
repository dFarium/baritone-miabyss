import type { Rcon } from "./rcon.ts";

export interface Vec3 { readonly x: number; readonly y: number; readonly z: number }
/** Caja con ambos extremos incluidos. */
export interface Box { readonly min: Vec3; readonly max: Vec3 }

const LAYER_HEIGHT = 3;
export const TOP_Y = 62;
/** Se restaura también el entorno: un controlador puede romper o colocar bloques fuera del volumen. */
const MARGIN = 8;
const MAX_FILL = 32_768;
const ORE_SHARE = 0.09;
const ORE_SEED = 20261223;
/** Alto de cada pasada de `bench:team`. */
export const PASS_HEIGHT = 5;

export interface Terrain { readonly name: string; readonly box: Box; readonly ores: boolean }

/** La misma caja al fondo de una cuenca: `depth` bloques de pared por encima, a ras del área, como en el pozo real. */
export const sunken = ({ min, max }: Box, depth: number): Box => ({ min: { ...min, y: min.y - depth }, max: { ...max, y: max.y - depth } });

/** Lo que se rellena de piedra y lo que se vacía. Con la caja a ras de la superficie no hay paredes. */
export function surroundings(box: Box): { readonly stone: Box; readonly air: readonly Box[] } {
  const solid = solidBox(box);
  const stone: Box = { ...solid, max: { ...solid.max, y: TOP_Y } };
  const above: Box = { min: { ...solid.min, y: TOP_Y + 1 }, max: { ...solid.max, y: TOP_Y + MARGIN } };
  const basin: Box = { min: { ...box.min, y: box.max.y + 1 }, max: { ...box.max, y: TOP_Y } };
  return { stone, air: box.max.y < TOP_Y ? [above, basin] : [above] };
}

export const arena = (x: number, size: number, height = LAYER_HEIGHT, depth = size): Box => ({
  min: { x, y: TOP_Y - height + 1, z: 0 },
  max: { x: x + size - 1, y: TOP_Y, z: depth - 1 },
});

export const TERRAINS = {
  piedra: { name: "piedra", box: arena(0, 48), ores: false },
  sector: { name: "sector", box: arena(96, 16), ores: false },
  mineral: { name: "mineral", box: arena(160, 48), ores: true },
  /** Varias pasadas: 5 de 3 o 3 de 5. Con 17 de lado queda un carril de 2, como en los 128 reales. */
  profundo: { name: "profundo", box: arena(240, 17, 15), ores: false },
  /** Una pasada de 5: 1.445 bloques, que caben en un inventario vacío. */
  recogida: { name: "recogida", box: arena(288, 17, 5), ores: false },
  vetas: { name: "vetas", box: arena(336, 17, 15), ores: true },
  /** Una pasada como la del sector real: minutos entre soltar un objeto y volver por él. */
  grande: { name: "grande", box: arena(400, 32, 5, 64), ores: false },
} as const satisfies Record<string, Terrain>;

/** Área de `bench:team`: 8 x 2 chunks alineados, una franja de 16 x 32 por worker. No se precarga en el resto. */
export const teamTerrain = (height: number): Terrain => ({ name: "equipo", box: arena(448, 128, height, 32), ores: false });
export const TEAM_TERRAIN: Terrain = teamTerrain(PASS_HEIGHT);

export const volume = ({ min, max }: Box): number =>
  (max.x - min.x + 1) * (max.y - min.y + 1) * (max.z - min.z + 1);

/** Parte la caja en trozos que respetan el límite de bloques por comando. */
export function split(box: Box): Box[] {
  if (volume(box) <= MAX_FILL) return [box];
  const axis = (["x", "y", "z"] as const).reduce((a, b) =>
    box.max[b] - box.min[b] > box.max[a] - box.min[a] ? b : a);
  const middle = Math.floor((box.min[axis] + box.max[axis]) / 2);
  return [
    ...split({ min: box.min, max: { ...box.max, [axis]: middle } }),
    ...split({ min: { ...box.min, [axis]: middle + 1 }, max: box.max }),
  ];
}

const at = ({ x, y, z }: Vec3): string => `${x} ${y} ${z}`;
const range = (box: Box): string => `${at(box.min)} ${at(box.max)}`;
const shiftZ = (v: Vec3, dz: number): Vec3 => ({ ...v, z: v.z + dz });

/** mulberry32: generador pequeño y determinista; Math.random no admite semilla. */
export function seededRandom(seed: number): () => number {
  let state = seed >>> 0;
  return () => {
    state = (state + 0x6d2b79f5) >>> 0;
    let t = state;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4_294_967_296;
  };
}

export interface OreBlock { readonly pos: Vec3; readonly block: string }

/** Vetas conectadas, siempre iguales para la misma caja y semilla. */
export function generateOres(box: Box, seed = ORE_SEED): OreBlock[] {
  const random = seededRandom(seed);
  const integer = (min: number, max: number) => min + Math.floor(random() * (max - min + 1));
  const target = Math.round(volume(box) * ORE_SHARE);
  const placed = new Map<string, OreBlock>();
  const inside = (p: Vec3) => (["x", "y", "z"] as const).every((k) => p[k] >= box.min[k] && p[k] <= box.max[k]);
  while (placed.size < target) {
    // Proporción y tamaño de veta de la tabla pública "layerone_default" de Orey.
    const [block, size] = random() < 0.4
      ? ["minecraft:coal_ore", integer(3, 10)] as const
      : ["minecraft:iron_ore", integer(1, 4)] as const;
    const frontier: Vec3[] = [{
      x: integer(box.min.x, box.max.x), y: integer(box.min.y, box.max.y), z: integer(box.min.z, box.max.z),
    }];
    for (let grown = 0; grown < size && frontier.length > 0 && placed.size < target;) {
      const pos = frontier.splice(integer(0, frontier.length - 1), 1)[0]!;
      if (!inside(pos) || placed.has(at(pos))) continue;
      placed.set(at(pos), { pos, block });
      grown++;
      for (const d of [-1, 1]) {
        frontier.push({ ...pos, x: pos.x + d }, { ...pos, y: pos.y + d }, { ...pos, z: pos.z + d });
      }
    }
  }
  return [...placed.values()];
}

/** La piedra que rodea al volumen y lo contiene: fuera de él tampoco debe faltar nada. */
export function solidBox({ min, max }: Box): Box {
  return {
    min: { x: min.x - MARGIN, y: min.y - MARGIN, z: min.z - MARGIN },
    max: { x: max.x + MARGIN, y: max.y, z: max.z + MARGIN },
  };
}

/** Reinicia el terreno. El orden importa: primero la piedra, luego el aire y al final los minerales. */
export async function prepareTerrain(rcon: Rcon, terrain: Terrain): Promise<void> {
  const { stone, air } = surroundings(terrain.box);
  for (const part of split(stone)) await fill(rcon, part, "minecraft:stone");
  for (const part of air.flatMap(split)) await fill(rcon, part, "minecraft:air");
  if (terrain.ores) {
    for (const { pos, block } of generateOres(terrain.box)) await fill(rcon, { min: pos, max: pos }, block);
  }
  await rcon.command("kill @e[type=!minecraft:player]");
  const solidBlocks = await countSolid(rcon, terrain.box);
  if (solidBlocks !== volume(terrain.box)) {
    throw new Error(`Terreno ${terrain.name}: ${solidBlocks} bloques sólidos de ${volume(terrain.box)}`);
  }
}

export async function fill(rcon: Rcon, box: Box, block: string): Promise<void> {
  const reply = await rcon.command(`fill ${range(box)} ${block}`);
  if (!/^(Successfully filled|No blocks were filled)/.test(reply)) throw new Error(`fill falló: ${reply}`);
}

/** "Test passed. Count: N" -> N; "Test failed" -> null; cualquier otra respuesta es un error. */
export function parseTest(reply: string): number | null {
  const passed = /^Test passed[.,] count: (\d+)$/i.exec(reply.trim());
  if (passed) return Number(passed[1]);
  if (/^Test failed/i.test(reply)) return null;
  throw new Error(`Respuesta inesperada: ${reply}`);
}

/** Bloques que no son aire. Compara la caja consigo misma: no modifica el mundo y sirve en vanilla. */
export async function countSolid(rcon: Rcon, box: Box): Promise<number> {
  let total = 0;
  for (const part of split(box)) {
    total += parseTest(await rcon.command(`execute if blocks ${range(part)} ${at(part.min)} masked`)) ?? 0;
  }
  return total;
}

/** Las copias de referencia quedan apartadas en Z, dentro de los mismos chunks cargados a la fuerza. */
export const REFERENCE_DZ = 96;

export async function saveReference(rcon: Rcon, box: Box): Promise<void> {
  for (const part of split(box)) {
    const reply = await rcon.command(`clone ${range(part)} ${at(shiftZ(part.min, REFERENCE_DZ))}`);
    if (!/^(Successfully cloned|No blocks were cloned)/.test(reply)) throw new Error(`clone falló: ${reply}`);
  }
}

export async function matchesReference(rcon: Rcon, box: Box): Promise<boolean> {
  for (const part of split(box)) {
    const reply = await rcon.command(`execute if blocks ${range(part)} ${at(shiftZ(part.min, REFERENCE_DZ))} all`);
    if (parseTest(reply) === null) return false;
  }
  return true;
}

const GAME_RULES: Record<string, string> = {
  advance_time: "false",
  advance_weather: "false",
  spawn_mobs: "false",
  block_drops: "false",
  random_tick_speed: "0",
};

/** Deja el mundo en las condiciones fijas del diseño y mantiene cargados los terrenos. */
export async function prepareWorld(rcon: Rcon, terrains: readonly Terrain[] = Object.values(TERRAINS)): Promise<void> {
  for (const [rule, value] of Object.entries(GAME_RULES)) {
    const reply = await rcon.command(`gamerule ${rule} ${value}`);
    if (!reply.includes(value)) throw new Error(`gamerule ${rule}: ${reply}`);
  }
  await rcon.command("time set noon");
  await rcon.command("weather clear");
  for (const { box } of terrains) {
    const [x1, z1] = [box.min.x - MARGIN, box.min.z - MARGIN];
    const [x2, z2] = [box.max.x + MARGIN, box.max.z + REFERENCE_DZ + MARGIN];
    await rcon.command(`forceload add ${x1} ${z1} ${x2} ${z2}`);
    for (const [x, z] of [[x1, z1], [x2, z1], [x1, z2], [x2, z2]]) await waitLoaded(rcon, x!, z!);
  }
}

async function waitLoaded(rcon: Rcon, x: number, z: number): Promise<void> {
  for (let attempt = 0; attempt < 100; attempt++) {
    if (parseTest0(await rcon.command(`execute if loaded ${x} 0 ${z}`))) return;
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  throw new Error(`El chunk de ${x}, ${z} no se cargó`);
}

const parseTest0 = (reply: string): boolean => /^Test passed/i.test(reply);
