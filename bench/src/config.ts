import { join } from "node:path";

export const BENCH_DIR = join(import.meta.dirname, "..");
export const RUNTIME_DIR = join(BENCH_DIR, ".runtime");

export const flag = (name: string): string | undefined =>
  process.argv.find((a) => a.startsWith(`--${name}=`))?.split("=")[1];

/** `--mc=1.21.11` elige otra versión; cada una usa su propio mundo. */
export const MINECRAFT_VERSION = flag("mc") ?? "26.3";
/** `--ports=100` desplaza todos los puertos, para convivir con otro servidor abierto. */
export const OFFSET = Number(flag("ports") ?? 0);
/** Un servidor desplazado nunca comparte carpeta con el normal: pisaría su configuración y su mundo. */
export const SERVER_DIR = join(RUNTIME_DIR,
  MINECRAFT_VERSION === "26.3" && OFFSET === 0 ? "server" : `server-${MINECRAFT_VERSION}${OFFSET ? `-p${OFFSET}` : ""}`);

/** Todo escucha solo en localhost: el servidor no autentica jugadores. */
export const HOST = "127.0.0.1";
export const PORTS = {
  /** Puerto al que se conecta el cliente: pasa por la latencia simulada. */
  client: 25565 + OFFSET,
  /** Puerto real del servidor, sin latencia. */
  server: 25566 + OFFSET,
  rcon: 25576 + OFFSET,
  toxiproxyApi: 8474 + OFFSET,
} as const;

export const JAVA_MAJOR = 25;

export interface Artifact {
  readonly file: string;
  readonly url: string;
  readonly sha256: string;
}

const paper = (file: string, sha256: string): Artifact =>
  ({ file, sha256, url: `https://fill-data.papermc.io/v1/objects/${sha256}/${file}` });

const PAPER_BUILDS: Record<string, Artifact> = {
  "26.3": paper("paper-26.3-278.jar", "4f241ca112ac83c862ef6ccb06fa9b6f89a2e65a3ca20d0d3e0ab90815683a80"),
  "1.21.11": paper("paper-1.21.11-133.jar", "2b1e11c038d4ea44d7932c3bbd00c41b120f7e5b7824dd008fdc4dd18e5e8db1"),
};

const selected = PAPER_BUILDS[MINECRAFT_VERSION];
if (!selected) throw new Error(`Versión sin Paper configurado: ${MINECRAFT_VERSION}`);
export const PAPER: Artifact = selected;

export const TOXIPROXY: Artifact = {
  file: "toxiproxy-server-2.13.0.exe",
  url: "https://github.com/Shopify/toxiproxy/releases/download/v2.13.0/toxiproxy-server-windows-amd64.exe",
  sha256: "04b710eefd7690c89f7cc67289e3e14618f1ff3c26e4a5f752a34a879b895bab",
};

export const BARITONE: Artifact = {
  file: "baritone-api-fabric-1.20.0.jar",
  url: "https://github.com/cabaletta/baritone/releases/download/v1.20.0/baritone-api-fabric-1.20.0.jar",
  sha256: "49adfc063cfbfd0b6f08e9d814359807baa2d1768c0d39d6c5968268547cbca6",
};
