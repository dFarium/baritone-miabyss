/**
 * Las pociones y la comida de `bench:orq --pociones=N --comida=N` (docs/15-pociones-y-comida.md): lo que llevan el
 * worker y los cofres `potions` y `food`, y lo que debe cumplirse al terminar.
 */
import type { ClientTick, ServerEvent } from "./metrics.ts";
import type { ToolChest } from "./niche.ts";

/** Prisa II de 180 s. La marca en `custom_data` sirve para contarlas. */
export const HASTE_POTION = 'minecraft:potion[potion_contents={custom_effects:[{id:"minecraft:haste",amplifier:1,duration:3600}]},custom_data={bench:"haste"}]';
/** La trampa: prisa I, que no debe beberse. */
export const TRAP_POTION = 'minecraft:potion[potion_contents={custom_effects:[{id:"minecraft:haste",amplifier:0,duration:3600}]},custom_data={bench:"trap"}]';
export const BREAD = "minecraft:bread";
export const ROTTEN = "minecraft:rotten_flesh";
export const BOTTLE = "minecraft:glass_bottle";
/** Cómo se cuenta cada cosa con `clear` y `if items`. */
export const COUNTED = {
  potions: 'minecraft:potion[custom_data~{bench:"haste"}]',
  trapPotions: 'minecraft:potion[custom_data~{bench:"trap"}]',
  bread: BREAD,
  rotten: ROTTEN,
  bottles: BOTTLE,
} as const;
export type Counted = keyof typeof COUNTED;
export const ROTTEN_COUNT = 8;
/** Con cuánta hambre empieza el worker cuando hay comida que probar. */
export const START_FOOD = 10;
/** Nunca debe bajar de aquí, y con comida de sobra debe acabar por encima de `FED`. */
const LOWEST_FOOD = 6;
const FED = 14;
const HASTE_SHARE = 0.8;
const STONE_BLOCKS: ReadonlySet<string> = new Set(["minecraft:stone", "minecraft:cobblestone"]);

const slot = ({ chest: { x, y, z } }: ToolChest, index: number, item: string): string =>
  `item replace block ${x} ${y} ${z} container.${index} with ${item}`;

/** La trampa primero, para que un descuido la tome. */
export const potionChestCommands = (chest: ToolChest, potions: number): string[] =>
  [TRAP_POTION, ...Array.from({ length: potions }, () => HASTE_POTION)].map((item, i) => slot(chest, i, item));

export const foodChestCommands = (chest: ToolChest, bread: number): string[] => [
  `${ROTTEN} ${ROTTEN_COUNT}`,
  ...Array.from({ length: Math.ceil(bread / 64) }, (_, i) => `${BREAD} ${Math.min(64, bread - 64 * i)}`),
].map((item, i) => slot(chest, i, item));

export interface SuppliesData {
  /** Lo entregado en total, entre los cofres y la mano; null sin esa opción. */
  readonly potions: number | null;
  readonly food: number | null;
  /** Lo que queda al terminar en los inventarios y en todos los cofres. */
  readonly inHand: Readonly<Record<Counted, number>>;
  readonly inChests: Readonly<Record<Counted, number>>;
}

export interface SuppliesMetrics {
  readonly pociones: number;
  /** Roturas de piedra con prisa por poción bebida; null sin ninguna. */
  readonly bloquesPorPocion: number | null;
  readonly comidas: number;
  /** Null si los ticks no anotan el hambre. */
  readonly hambreMinima: number | null;
}

/** El último tick anotado hasta ese momento. */
function tickAt(ticks: readonly ClientTick[], ms: number): ClientTick | undefined {
  let low = 0;
  let high = ticks.length;
  while (low < high) {
    const middle = (low + high) >> 1;
    if (ticks[middle]!.ms! <= ms) low = middle + 1;
    else high = middle;
  }
  return ticks[low - 1];
}

export function evaluateSupplies(data: SuppliesData | null, workers: readonly { readonly name: string; readonly ticks: readonly ClientTick[] }[],
  breaks: readonly ServerEvent[]): { readonly metrics: SuppliesMetrics; readonly motivos: string[] } {
  const motivos: string[] = [];
  const all = workers.flatMap((w) => w.ticks);
  const sum = (value: (t: ClientTick) => number | undefined) => all.reduce((n, t) => n + (value(t) ?? 0), 0);
  const drunk = sum((t) => t.consume?.drank);
  const eaten = sum((t) => t.consume?.ate);
  const levels = all.flatMap((t) => t.food === undefined ? [] : [t.food]);

  const usedUp = data !== null && data.inHand.potions + data.inChests.potions === 0;
  let hasted = 0;
  let judged = 0;
  for (const { name, ticks } of workers) {
    const timed = ticks.filter((t) => t.ms !== undefined);
    const first = timed.find((t) => t.consume?.drank)?.ms;
    if (first === undefined) continue;
    const end = usedUp ? timed.findLast((t) => t.haste >= 2)?.ms ?? first : Infinity;
    for (const event of breaks) {
      if (event.player !== name || !STONE_BLOCKS.has(event.state!) || !(event.ms! >= first && event.ms! <= end)) continue;
      judged++;
      if (tickAt(timed, event.ms!)!.haste >= 2) hasted++;
    }
  }

  if (data) {
    const { inHand, inChests } = data;
    const left = (item: Counted) => inHand[item] + inChests[item];
    if (data.potions !== null) {
      if (drunk + left("potions") !== data.potions) motivos.push(`pociones: había ${data.potions}, se bebieron ${drunk} y quedan ${left("potions")}`);
      if (inChests.trapPotions !== 1 || inHand.trapPotions !== 0) motivos.push("se tomó la poción trampa");
      if (left("bottles") !== drunk) motivos.push(`${left("bottles")} botellas vacías tras beber ${drunk} pociones`);
      const warnings = all.filter((t) => t.consume?.missing === "potion").length;
      if (data.potions === 0 && warnings !== workers.length) motivos.push(`sin pociones: ${warnings} avisos en vez de ${workers.length}`);
      if (data.potions > 0 && drunk === 0) motivos.push("no se bebió ninguna poción");
      if (judged > 0 && hasted < judged * HASTE_SHARE) motivos.push(`solo ${hasted} de ${judged} roturas de piedra con prisa`);
    }
    if (data.food !== null) {
      if (eaten + left("bread") !== data.food) motivos.push(`pan: había ${data.food}, se comieron ${eaten} y quedan ${left("bread")}`);
      if (inChests.rotten !== ROTTEN_COUNT || inHand.rotten !== 0) motivos.push("se tomó la carne podrida");
      if (eaten === 0) motivos.push("no se comió nada");
      const lowest = Math.min(...levels);
      if (lowest < LOWEST_FOOD) motivos.push(`el hambre bajó a ${lowest}`);
      for (const { name, ticks } of workers) {
        const last = ticks.findLast((t) => t.food !== undefined)?.food ?? 0;
        if (left("bread") > 0 && last <= FED) motivos.push(`${name} terminó con el hambre en ${last} y quedando pan`);
      }
    }
    for (const { name, ticks } of workers) {
      if (ticks.some((t) => t.health !== undefined && t.health <= 0)) motivos.push(`${name} murió`);
    }
  }

  return {
    metrics: {
      pociones: drunk,
      bloquesPorPocion: drunk > 0 ? Math.round(hasted / drunk) : null,
      comidas: eaten,
      hambreMinima: levels.length > 0 ? Math.min(...levels) : null,
    },
    motivos,
  };
}
