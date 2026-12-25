import { execFile } from "node:child_process";
import { randomBytes } from "node:crypto";
import { mkdir, readdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { promisify } from "node:util";
import { installBackpacks } from "./backpacks.ts";
import { HOST, JAVA_MAJOR, PORTS } from "./config.ts";
import { assertPortsFree, launch, waitForExit, waitUntilReady } from "./process.ts";
import { Rcon } from "./rcon.ts";
import { ensureServerJar, installVariant, variantDir, VARIANTS, type Variant } from "./variants.ts";

const run = promisify(execFile);

export async function findJava(): Promise<string> {
  const candidates: string[] = [];
  if (process.env.JAVA_HOME) candidates.push(join(process.env.JAVA_HOME, "bin", "java.exe"));
  const adoptium = join(process.env.ProgramFiles ?? "C:\\Program Files", "Eclipse Adoptium");
  for (const dir of await readdir(adoptium).catch(() => [])) candidates.push(join(adoptium, dir, "bin", "java.exe"));
  for (const java of candidates) {
    const version = await run(java, ["-version"]).then((r) => r.stderr, () => "");
    if (version.includes(`version "${JAVA_MAJOR}`)) return java;
  }
  throw new Error(`No encuentro Java ${JAVA_MAJOR}. Instala Temurin ${JAVA_MAJOR} o define JAVA_HOME.`);
}

/** Stone desde y=-63 hasta y=62: el suelo que pisa el jugador está en y=63. */
const FLAT_WORLD = {
  biome: "minecraft:plains",
  features: false,
  lakes: false,
  layers: [{ block: "minecraft:bedrock", height: 1 }, { block: "minecraft:stone", height: 126 }],
  structure_overrides: [],
};

/** `backpacks`: el jar de ShulkerPacks; sin él, el servidor no lo lleva. */
export interface ServerOptions { readonly maxPlayers?: number; readonly heap?: string; readonly backpacks?: string | null }

export function serverProperties(rconPassword: string, maxPlayers = 4): string {
  const values: Record<string, string | number | boolean> = {
    "server-ip": HOST,
    "server-port": PORTS.server,
    "online-mode": false,
    "enforce-secure-profile": false,
    // 26.3 la activa por defecto; no hace falta porque solo se escucha en localhost.
    "white-list": false,
    "enable-rcon": true,
    "rcon.port": PORTS.rcon,
    "rcon.password": rconPassword,
    "broadcast-rcon-to-ops": false,
    "level-type": "minecraft:flat",
    "generator-settings": JSON.stringify(FLAT_WORLD),
    "level-seed": "1",
    "generate-structures": false,
    gamemode: "survival",
    difficulty: "peaceful",
    "spawn-protection": 0,
    "max-players": maxPlayers,
    "view-distance": 8,
    "simulation-distance": 8,
    "pause-when-empty-seconds": -1,
    motd: "mining-bench",
  };
  return Object.entries(values).map(([key, value]) => `${key}=${value}`).join("\n") + "\n";
}

export interface BenchServer { readonly rcon: Rcon; stop(): Promise<void> }

export async function startServer(variant: Variant = VARIANTS.paper, { maxPlayers, heap = "1G", backpacks = null }: ServerOptions = {}): Promise<BenchServer> {
  await assertPortsFree([PORTS.server, PORTS.rcon]);
  const [java, jar] = await Promise.all([findJava(), ensureServerJar(variant)]);
  const dir = variantDir(variant);
  await mkdir(dir, { recursive: true });
  await installVariant(variant, dir);
  await installBackpacks(dir, backpacks);
  const password = randomBytes(16).toString("hex");
  await writeFile(join(dir, "server.properties"), serverProperties(password, maxPlayers));
  // El usuario aceptó el EULA de Minecraft el 2026-12-23.
  await writeFile(join(dir, "eula.txt"), "eula=true\n");

  // El mundo es mínimo: 1 GB basta para un jugador y permite abrir varias instancias a la vez.
  const logPath = join(dir, "console.log");
  const server = launch(java, ["-Xms256M", `-Xmx${heap}`, "-XX:+UseSerialGC", "-jar", jar, "--nogui"], dir, logPath);
  try {
    const rcon = await waitUntilReady(
      variant.id, server, () => Rcon.connect(HOST, PORTS.rcon, password), 300_000, logPath);
    return {
      rcon,
      async stop() {
        await rcon.command("stop").catch(() => undefined);
        if (!await waitForExit(server, 30_000)) console.warn(`${variant.id} no cerró a tiempo y se terminó a la fuerza`);
        rcon.close();
      },
    };
  } catch (error) {
    server.child.kill();
    throw error;
  }
}
