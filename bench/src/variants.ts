import { createHash } from "node:crypto";
import { copyFile, mkdir, readFile, rename, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { ensureArtifact } from "./artifacts.ts";
import { BENCH_DIR, MINECRAFT_VERSION, PAPER, RUNTIME_DIR, SERVER_DIR, type Artifact } from "./config.ts";

export type VariantId = "paper" | "vanilla" | "cartridge" | "cartridge-orey";

/** Mojang solo publica SHA-1. */
export interface Sha1Artifact { readonly file: string; readonly url: string; readonly sha1: string }

/** `name` es fijo, sin versión: al actualizar se reemplaza el jar en vez de cargar dos. */
export interface PluginSpec { readonly name: string; readonly artifact: Artifact }
/** `from` es relativo a `bench/`; `to`, a la carpeta del servidor. */
export interface ConfigFile { readonly from: string; readonly to: string }

export interface Variant {
  readonly id: VariantId;
  readonly jar: Artifact | Sha1Artifact;
  /** Única versión admitida; sin ella, la que diga `--mc`. */
  readonly minecraft?: string;
  readonly plugins: readonly PluginSpec[];
  readonly configs: readonly ConfigFile[];
  /** Si admite `bench-probe`. */
  readonly probe: boolean;
  /** Si el servidor repone mineral en posiciones ya rotas: el plugin puede contar más bloques que los que faltan. */
  readonly repone: boolean;
}

const release = (repo: string, tag: string, file: string, sha256: string): Artifact =>
  ({ file, sha256, url: `https://github.com/MineInAbyss/${repo}/releases/download/${tag}/${file}` });

const VANILLA_SHA1 = "33680f5f2ac32864d6d7cf5e56a705fdb3e05f4c";
const VANILLA: Sha1Artifact = {
  file: "vanilla-server-26.3.jar",
  url: `https://piston-data.mojang.com/v1/objects/${VANILLA_SHA1}/server.jar`,
  sha1: VANILLA_SHA1,
};

const CARTRIDGE = release("Cartridge", "v26.3-73", "cartridge-paperclip-26.3-73.jar",
  "7b592f1069d32f331d10ae0ff758c7103b3f1a25816fc2cdb7b2b7c1c9784cce");

/** Orey exige Idofront y Geary. */
const OREY_PLUGINS: readonly PluginSpec[] = [
  {
    name: "idofront.jar",
    artifact: release("Idofront", "v2.0.2-dev.24", "idofront-2.0.2-dev.24.jar",
      "dfd52da485adbb7f5c623d1900263a661f6eff1c408cb4fc2dae217f2cc8f35c"),
  },
  {
    name: "geary.jar",
    artifact: release("geary-papermc", "v0.35.0-dev.44", "geary-0.35.0-dev.44.jar",
      "777db7d0512b87f3a9ceeb97d1c4f64e26d719ff1d2be8f1906d6eae384cf9dd"),
  },
  {
    name: "orey.jar",
    artifact: release("Orey", "v1.0.0", "orey-1.0.0.jar",
      "894a10e746fe891075f3a40d34bb9d50321283141fc17b2af05b6eddd9454be4"),
  },
];

export const VARIANTS: Readonly<Record<VariantId, Variant>> = {
  paper: { id: "paper", jar: PAPER, plugins: [], configs: [], probe: true, repone: false },
  vanilla: { id: "vanilla", jar: VANILLA, minecraft: "26.3", plugins: [], configs: [], probe: false, repone: false },
  cartridge: { id: "cartridge", jar: CARTRIDGE, minecraft: "26.3", plugins: [], configs: [], probe: true, repone: false },
  "cartridge-orey": {
    id: "cartridge-orey", jar: CARTRIDGE, minecraft: "26.3", plugins: OREY_PLUGINS,
    configs: [{ from: "config/orey.yml", to: "plugins/Orey/config.yml" }], probe: true, repone: true,
  },
};

export function parseVariant(name: string, minecraft: string = MINECRAFT_VERSION): Variant {
  if (!Object.hasOwn(VARIANTS, name)) {
    throw new Error(`Variante desconocida "${name}". Opciones: ${Object.keys(VARIANTS).join(", ")}`);
  }
  const variant = VARIANTS[name as VariantId];
  if (variant.minecraft && variant.minecraft !== minecraft) {
    throw new Error(`La variante ${name} solo admite Minecraft ${variant.minecraft}, no ${minecraft}`);
  }
  return variant;
}

/** Una carpeta por variante, para no mezclar mundos. Paper conserva la de siempre. */
export const variantDir = ({ id }: Variant, base: string = SERVER_DIR): string =>
  id === "paper" ? base : `${base}-${id}`;

/**
 * Como `ensureArtifact`, pero con SHA-1: es lo único que publica Mojang. Es más débil que SHA-256,
 * pero el valor queda fijado en el código y detecta descargas corruptas o un jar cambiado.
 */
async function ensureSha1Artifact(artifact: Sha1Artifact): Promise<string> {
  const dir = join(RUNTIME_DIR, "artifacts");
  const path = join(dir, artifact.file);
  const matches = (data: Uint8Array) => createHash("sha1").update(data).digest("hex") === artifact.sha1;
  const existing = await readFile(path).catch(() => null);
  if (existing) {
    if (!matches(existing)) throw new Error(`Hash incorrecto en ${path}. Bórralo para volver a descargarlo.`);
    return path;
  }
  console.log(`Descargando ${artifact.file}...`);
  const response = await fetch(artifact.url, { headers: { "User-Agent": "mining-bench/0.1" } });
  if (!response.ok) throw new Error(`Descarga de ${artifact.file}: HTTP ${response.status}`);
  const data = new Uint8Array(await response.arrayBuffer());
  if (!matches(data)) throw new Error(`${artifact.file} no coincide con el hash fijado`);
  await mkdir(dir, { recursive: true });
  await writeFile(`${path}.tmp`, data);
  await rename(`${path}.tmp`, path);
  return path;
}

export const ensureServerJar = ({ jar }: Variant): Promise<string> =>
  "sha1" in jar ? ensureSha1Artifact(jar) : ensureArtifact(jar);

/**
 * Deja los plugins y la configuración de la variante en `dir`. No borra nada; solo sobrescribe sus
 * propios destinos. `bench-probe` no se instala aquí: se compila aparte.
 */
export async function installVariant(
  variant: Variant, dir: string = variantDir(variant), ensure: (artifact: Artifact) => Promise<string> = ensureArtifact,
): Promise<void> {
  const copy = async (source: string, to: string) => {
    const target = join(dir, to);
    await mkdir(dirname(target), { recursive: true });
    await copyFile(source, target);
  };
  for (const { name, artifact } of variant.plugins) await copy(await ensure(artifact), join("plugins", name));
  for (const { from, to } of variant.configs) await copy(join(BENCH_DIR, from), to);
}
