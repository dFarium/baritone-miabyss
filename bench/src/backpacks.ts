/**
 * Las mochilas de `bench:orq --mochilas=N` (docs/17-mochilas.md): el plugin ShulkerPacks, las cajas que lleva cada
 * worker y lo que debe cumplirse al terminar. El plugin lo compila `gradle.ts` desde su código, que no está aquí.
 */
import { copyFile, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";
import type { Artifact } from "./config.ts";
import type { ItemCounts } from "./metrics.ts";
import { parseTest } from "./terrain.ts";

export const MAX_PACKS = 9;
export const PACKS_COMMIT = "4f1618ddc3978d4bf0a52b7a196583fbfb45c9ae";
const PACKS_SLOTS = 27;

const JAVA = "src/main/java/me/darkolythe/shulkerpacks";
const RESOURCES = "src/main/resources";
/** Cada archivo del plugin, con la ruta que tiene en su repositorio y su hash en ese commit. */
export const PACKS_SOURCES: readonly (Artifact & { readonly path: string })[] = ([
  [`${JAVA}/CommandReload.java`, "5a21b9108c1e7cfc8be4936a7c907d3dbbe2443f9e6fe0f6c1f9c93ddeb50b10"],
  [`${JAVA}/ConfigHandler.java`, "4d0ceb6e679f9c27e97ecfe96482c4d8935c94f466a19ea1d7aa096a25a6c2a0"],
  [`${JAVA}/ShulkerHolder.java`, "1001a045b592c5d0bd031f12dacee7f46dd487dc133962619819f1b4882a510b"],
  [`${JAVA}/ShulkerListener.java`, "d762e1d3d960f7c8f7fa64cce68fbcffe396090fd63c6c2ddd25e4c9779fa831"],
  [`${JAVA}/ShulkerPacks.java`, "b9c2ec5de4466e9eb53e6f867382a4047ca2dd576d741283e0a6001610f5896a"],
  [`${RESOURCES}/config.yml`, "177aebac4ad2e816108b9ea3acd6431a369781cd7771767727eee49369088329"],
  [`${RESOURCES}/plugin.yml`, "f8049950965245625cd52c17ddf71efd3f975558ce1aa3e598379f530619e4a2"],
] as const).map(([path, sha256]) => ({
  path, sha256, file: `shulkerpacks-${PACKS_COMMIT.slice(0, 7)}-${path.split("/").at(-1)}`,
  url: `https://raw.githubusercontent.com/MineInAbyss/ShulkerPacks/${PACKS_COMMIT}/${path}`,
}));

/** El plugin solo deja abrirlas a operadores por defecto: se concede a todos sin hacer operador a nadie. */
const PERMISSIONS = "bench.mochilas:\n  default: true\n  children:\n    shulkerpacks.use: true\n";

/** Deja el plugin en el servidor o, con `jar` null, quita el que quedara de una corrida anterior. Antes de arrancarlo. */
export async function installBackpacks(serverDir: string, jar: string | null): Promise<void> {
  const target = join(serverDir, "plugins", "ShulkerPacks.jar");
  const permissions = join(serverDir, "permissions.yml");
  if (jar) {
    await mkdir(join(serverDir, "plugins"), { recursive: true });
    await copyFile(jar, target);
    await writeFile(permissions, PERMISSIONS);
  } else {
    await rm(target, { force: true });
    if (await readFile(permissions, "utf8").catch(() => null) === PERMISSIONS) await writeFile(permissions, "");
  }
}

export const packName = (worker: string, index: number): string => `${worker}-${index}`;

/** Al final del inventario: lejos de la barra, donde van picos, pociones y comida. */
export const backpackCommands = (worker: string, count: number): string[] => Array.from({ length: count }, (_, i) =>
  `item replace entity ${worker} inventory.${27 - MAX_PACKS + i} with minecraft:shulker_box[custom_name="${packName(worker, i + 1)}"]`);

export interface PackState {
  readonly worker: string;
  /** Null si la caja no tiene un nombre de mochila. */
  readonly name: string | null;
  readonly empty: boolean;
  /** Vacío sin `detail`. */
  readonly items: ItemCounts;
}

/**
 * Las cajas de shulker que lleva un worker. El juego recorta los datos anidados, así que cada dato se pide por su
 * ruta; con `detail`, además, el contenido casilla a casilla de las que no estén vacías.
 */
export async function readPacks(worker: string, ask: (command: string) => Promise<string>, detail: boolean): Promise<PackState[]> {
  const found: PackState[] = [];
  for (let slot = 0; slot < 36; slot++) {
    if (parseTest(await ask(`execute if items entity ${worker} container.${slot} minecraft:shulker_box`)) === null) continue;
    const components = `data get entity ${worker} Inventory[{Slot:${slot}b}].components`;
    const value = async (path: string): Promise<string | null> => {
      const reply = await ask(`${components}.${path}`);
      if (/^Found no elements/i.test(reply)) return null;
      const data = / has the following \w+ data: ([\s\S]*)$/.exec(reply);
      if (!data) throw new Error(`No se pudo leer la mochila: ${reply}`);
      return data[1]!.trim();
    };
    const name = /W\d+-\d+/.exec(await value(`"minecraft:custom_name"`) ?? "")?.[0] ?? null;
    const content = await value(`"minecraft:container"`);
    const empty = content === null || content === "[]";
    const items: Record<string, number> = {};
    for (let i = 0; detail && !empty && i < PACKS_SLOTS; i++) {
      const id = await value(`"minecraft:container"[{slot:${i}}].item.id`);
      if (id === null) continue;
      const type = id.replaceAll('"', "");
      // Un objeto suelto no lleva `count`.
      items[type] = (items[type] ?? 0) + Number(await value(`"minecraft:container"[{slot:${i}}].item.count`) ?? 1);
    }
    found.push({ worker, name, empty, items });
  }
  return found;
}

export interface BackpacksData {
  /** Mochilas entregadas a cada worker. */
  readonly each: number;
  /** Las que llevan al terminar. */
  readonly held: readonly PackState[];
}

/** Lo que no cumplen las mochilas al terminar. `trips` y `stows` salen de los ticks del cliente; null sin ticks. */
export function backpackProblems({ each, held }: BackpacksData, workers: readonly string[], trips: number | null, stows: number | null,
  sectors: number): string[] {
  const motivos: string[] = [];
  for (const worker of workers) {
    for (let i = 1; i <= each; i++) {
      const name = packName(worker, i);
      const found = held.filter((pack) => pack.worker === worker && pack.name === name);
      if (found.length !== 1) motivos.push(`${worker} acabó con ${found.length} mochilas ${name}`);
      for (const pack of found) {
        if (!pack.empty) motivos.push(`la mochila ${name} acabó con ${Object.values(pack.items).reduce((sum, n) => sum + n, 0)} unidades`);
      }
    }
  }
  if (trips !== null && trips >= sectors) motivos.push(`${trips} viajes para ${sectors} sectores excavados: las mochilas no ahorraron ninguno`);
  if (stows === 0) motivos.push("no se guardó nada en las mochilas");
  return motivos;
}
