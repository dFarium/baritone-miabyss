import { readFile } from "node:fs/promises";
import { join } from "node:path";
import { HOST, PORTS, SERVER_DIR } from "./config.ts";
import { Rcon } from "./rcon.ts";
import { parseTest, prepareTerrain, TERRAINS } from "./terrain.ts";

export const PICKAXE = "minecraft:netherite_pickaxe[enchantments={efficiency:5},unbreakable={}]";
/** Los dos picos de `bench:orq --picos=2` (docs/14). */
export const SILK_PICKAXE = "minecraft:netherite_pickaxe[enchantments={silk_touch:1,efficiency:5},unbreakable={}]";
export const FORTUNE_PICKAXE = "minecraft:netherite_pickaxe[enchantments={fortune:3,efficiency:5},unbreakable={}]";

/** Lo que un pico sin Toque de seda puede meter en el inventario en estos terrenos. */
export const DRAINED = ["cobblestone", "coal", "raw_iron", "gravel"].map((name) => `minecraft:${name}`);

/** `clear` con 0 solo cuenta. El pico no lleva Toque de seda: la piedra suelta cobblestone. */
export async function countItems(rcon: Rcon, item = "minecraft:cobblestone", target = "@a"): Promise<number> {
  const reply = await rcon.command(`clear ${target} ${item} 0`);
  if (/^No items were found/.test(reply)) return 0;
  const found = /^Found (\d+) matching/.exec(reply);
  if (!found) throw new Error(`No se pudo contar el inventario: ${reply}`);
  return Number(found[1]);
}

/** Hueco por hueco: el inventario entero por `data get` puede no caber en una respuesta RCON. */
export async function countFreeSlots(rcon: Rcon, target = "@a[limit=1]"): Promise<number> {
  let free = 0;
  for (let slot = 0; slot < 36; slot++) {
    if (parseTest(await rcon.command(`execute if items entity ${target} container.${slot} *`)) === null) free++;
  }
  return free;
}

/** Se conecta al servidor que ya levantó `npm run up`, con la contraseña que dejó en su configuración. */
async function connectToRunning(): Promise<Rcon> {
  const properties = await readFile(join(SERVER_DIR, "server.properties"), "utf8").catch(() => "");
  const password = /^rcon\.password=(.+)$/m.exec(properties)?.[1]?.trim();
  if (!password) throw new Error("El servidor no está preparado. Ejecuta antes: npm run up");
  return Rcon.connect(HOST, PORTS.rcon, password).catch((error: unknown) => {
    throw new Error("El servidor no responde. Ejecuta antes: npm run up", { cause: error });
  });
}

/** Restaura `piedra` y deja al jugador encima con el pico y 180 s de Haste II. */
export async function giveKit(): Promise<void> {
  const rcon = await connectToRunning();
  try {
    const online = await rcon.command("list");
    if (/There are 0 /.test(online)) throw new Error("No hay ningún jugador conectado. Entra primero al servidor.");
    const { min, max } = TERRAINS.piedra.box;
    const x = (min.x + max.x) / 2;
    const z = (min.z + max.z) / 2;
    await rcon.command(`tp @a ${x} ${max.y + 1} ${z}`);
    await prepareTerrain(rcon, TERRAINS.piedra);
    for (const command of [
      "gamemode survival @a",
      `tp @a ${x} ${max.y + 1} ${z}`,
      `item replace entity @a hotbar.0 with ${PICKAXE}`,
      "effect give @a minecraft:saturation 600 0 true",
      "effect give @a minecraft:haste 180 1",
    ]) console.log(await rcon.command(command));
  } finally {
    rcon.close();
  }
}
