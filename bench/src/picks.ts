/**
 * El recambio de picos de `bench:orq --recambio=N` (docs/14-herramientas.md, «Recambio de picos»): los picos con
 * desgaste que lleva el worker, los del cofre `tools` y lo que debe cumplirse al terminar.
 */
import type { ToolChest } from "./niche.ts";

/** Durabilidad de un pico de netherite. */
export const DURABILITY = 2031;
/** Con Irrompibilidad III cada bloque gasta un punto con probabilidad 1/4: un sector de 16 × 16 × 5 son unos 320. */
const UNBREAKING = 3;

export type PickType = "silk" | "fortune";
export const PICK_TYPES = ["silk", "fortune"] as const;
export interface PickItem { readonly type: PickType | "plain"; readonly damage: number }

/**
 * Daño de los picos con que empieza el worker. El mod pide recambio con 203 puntos o menos (10 %) y deja de usar el
 * pico con 101 o menos (5 %).
 * Con recambio: al de Toque de seda, que saca la piedra, le quedan 360; baja de 203 tras unos 160 puntos, o sea unos
 * 630 bloques, a mitad del sector. El de Fortuna solo pica mineral: le quedan 206 y lo pide al cabo de unos 12.
 * Sin recambio (`sin-picos`): quedan 230 y 130, es decir unos 130 y 30 puntos usables entre los dos (unos 640
 * bloques, también a mitad del sector): el de Fortuna sigue con la piedra cuando se gasta el otro.
 */
export const startDamage = (spares: boolean): Readonly<Record<PickType, number>> =>
  spares ? { silk: DURABILITY - 360, fortune: DURABILITY - 206 } : { silk: DURABILITY - 230, fortune: DURABILITY - 130 };
/** Los recambios trampa: les queda un 8 %, por debajo del umbral para tomarlos. */
export const TRAP_DAMAGE = DURABILITY - 162;
/** Por debajo de este porcentaje el pico se usó de más: 5 % menos el margen de la sincronización del daño. */
const LOWEST_ALLOWED = 4.5;

export const pickItem = (type: PickType, damage: number): string =>
  `minecraft:netherite_pickaxe[damage=${damage},enchantments={${type === "silk" ? "silk_touch:1" : "fortune:3"},efficiency:5,unbreaking:${UNBREAKING}}]`;

const slotCommand = ({ chest: { x, y, z } }: ToolChest, slot: number, item: string): string =>
  `item replace block ${x} ${y} ${z} container.${slot} with ${item}`;

/** Trampas por tipo: con `--recambio=0` queda una, para que haya algo que no deba tomarse. */
export const traps = (spares: number): number => Math.max(1, spares);

/** El cofre al empezar: primero las trampas, para que un descuido las tome, y después los nuevos. */
export function toolChestCommands(chest: ToolChest, spares: number): string[] {
  const items = PICK_TYPES.flatMap((type) => Array.from({ length: traps(spares) }, () => pickItem(type, TRAP_DAMAGE)));
  items.push(...PICK_TYPES.flatMap((type) => Array.from({ length: spares }, () => pickItem(type, 0))));
  return items.map((item, slot) => slotCommand(chest, slot, item));
}

/** La reposición de `sin-picos`: un pico nuevo de cada tipo, al final del cofre. */
export const restockCommands = (chest: ToolChest): string[] =>
  PICK_TYPES.map((type, i) => slotCommand(chest, 27 - PICK_TYPES.length + i, pickItem(type, 0)));

/** Una casilla del cofre y una del inventario; el daño no aparece en la respuesta de un pico sin usar. */
export const chestSlotQuery = ({ chest: { x, y, z } }: ToolChest, slot: number): string => `data get block ${x} ${y} ${z} Items[{Slot:${slot}b}]`;
export const playerSlotQuery = (player: string, slot: number): string => `data get entity ${player} Inventory[{Slot:${slot}b}]`;

/**
 * El pico de una casilla, o null si está vacía o tiene otra cosa. El juego recorta los datos anidados
 * (`components: {"..."}`), así que el daño y los encantamientos se piden aparte.
 */
export async function readPick(query: string, ask: (command: string) => Promise<string>): Promise<PickItem | null> {
  const reply = await ask(query);
  if (/^Found no elements/i.test(reply)) return null;
  if (!/ has the following \w+ data: /.test(reply)) throw new Error(`No se pudo leer la casilla: ${reply}`);
  if (!/id:\s*"minecraft:\w+_pickaxe"/.test(reply)) return null;
  const enchantments = await ask(`${query}.components."minecraft:enchantments"`);
  // Un pico sin usar no lleva daño.
  const damage = await ask(`${query}.components."minecraft:damage"`);
  return {
    type: /silk_touch/.test(enchantments) ? "silk" : /fortune/.test(enchantments) ? "fortune" : "plain",
    damage: Number(/data: (\d+)/.exec(damage)?.[1] ?? 0),
  };
}

export interface PicksData {
  /** Trampas puestas de cada tipo. */
  readonly traps: number;
  /** Picos entregados de cada tipo: en mano, en el cofre y repuestos. */
  readonly given: Readonly<Record<PickType, number>>;
  /** Los que quedan en los inventarios y en el cofre `tools`. */
  readonly held: readonly PickItem[];
  readonly chest: readonly PickItem[];
  /** La espera de `sin-picos`, en milisegundos de reloj; null si no la hubo. */
  readonly waited: { readonly worker: string; readonly from: number; readonly to: number } | null;
}

export const durability = ({ damage }: PickItem): number => Number((100 * (DURABILITY - damage) / DURABILITY).toFixed(2));

/** Lo que no cumplen los picos al terminar. `swaps` sale de los ticks del cliente; null sin ticks. */
export function pickProblems({ traps, given, held, chest }: PicksData, swaps: number | null): string[] {
  const motivos: string[] = [];
  const all = [...held, ...chest];
  for (const type of PICK_TYPES) {
    const found = all.filter((pick) => pick.type === type).length;
    if (found !== given[type]) motivos.push(`picos ${type}: había ${given[type]} y quedan ${found}`);
    const trapped = chest.filter((pick) => pick.type === type && pick.damage === TRAP_DAMAGE).length;
    if (trapped !== traps) motivos.push(`se tomó un pico ${type} dañado del cofre (quedan ${trapped} de ${traps})`);
  }
  const low = all.filter((pick) => durability(pick) < LOWEST_ALLOWED);
  if (low.length > 0) motivos.push(`${low.length} picos gastados de más; el peor, al ${Math.min(...low.map(durability))} %`);
  if (swaps !== null && swaps < 1) motivos.push("no se cambió ningún pico");
  return motivos;
}
