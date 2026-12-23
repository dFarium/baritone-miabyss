import { readFile } from "node:fs/promises";
import { join } from "node:path";
import { HOST, PORTS, SERVER_DIR } from "./config.ts";
import { Rcon } from "./rcon.ts";
import { prepareTerrain, TERRAINS } from "./terrain.ts";

export const PICKAXE = "minecraft:netherite_pickaxe[enchantments={efficiency:5},unbreakable={}]";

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
