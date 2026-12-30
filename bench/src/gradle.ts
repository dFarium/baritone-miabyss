import { spawn, type ChildProcess } from "node:child_process";
import { copyFile, mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { ensureArtifact } from "./artifacts.ts";
import { PACKS_COMMIT, PACKS_SOURCES } from "./backpacks.ts";
import { BENCH_DIR, OFFSET, RUNTIME_DIR } from "./config.ts";
import { findJava } from "./server.ts";

const REPO = join(BENCH_DIR, "..");
export const PROBE_DIR = join(REPO, "mining-probe");
export const CLIENT_DIR = join(REPO, "bench-client");
/** Cada instancia tiene su carpeta de juego; la primera conserva la de siempre. */
export const CLIENT_RUN = join(CLIENT_DIR, OFFSET <= 100 ? "run" : `run-p${OFFSET}`);
const PLUGIN_DIR = join(REPO, "bench-probe");

export interface GradleRun { readonly child: ChildProcess; readonly exit: Promise<number | null>; output(): string }

export async function gradle(dir: string, ...args: string[]): Promise<GradleRun> {
  const JAVA_HOME = dirname(dirname(await findJava()));
  const child = spawn("cmd", ["/c", ".\\gradlew.bat", "--console=plain", ...args],
    { cwd: dir, stdio: ["ignore", "pipe", "pipe"], env: { ...process.env, JAVA_HOME } });
  let output = "";
  const collect = (d: Buffer) => { output += d.toString(); };
  child.stdout.on("data", collect);
  child.stderr.on("data", collect);
  return { child, exit: new Promise((resolve) => child.once("close", resolve)), output: () => output };
}

async function build(dir: string, ...args: string[]): Promise<void> {
  const run = await gradle(dir, "build", ...args);
  if (await run.exit !== 0) throw new Error(`No compila ${dir}:\n${run.output().slice(-4_000)}`);
}

/** Compila el plugin, el registro y el cliente de pruebas. */
export async function buildAll(baritone: string): Promise<void> {
  await build(PLUGIN_DIR);
  await build(PROBE_DIR, "-Pmc=26.3");
  await build(CLIENT_DIR, `-PbaritoneJar=${baritone}`);
}

/**
 * Compila ShulkerPacks desde sus fuentes, con hash fijado, con el `gradlew` y la `paper-api` de `bench-probe`. Todo
 * queda en `.runtime/`, así que las veces siguientes no se descarga nada. Devuelve el jar.
 */
export async function buildBackpacks(): Promise<string> {
  const dir = join(RUNTIME_DIR, `shulkerpacks-${PACKS_COMMIT.slice(0, 7)}`);
  for (const source of PACKS_SOURCES) {
    await mkdir(dirname(join(dir, source.path)), { recursive: true });
    await copyFile(await ensureArtifact(source), join(dir, source.path));
  }
  const api = /'io\.papermc\.paper:paper-api:[^']+'/.exec(await readFile(join(PLUGIN_DIR, "build.gradle"), "utf8"))?.[0];
  if (!api) throw new Error("No encuentro la versión de paper-api en bench-probe/build.gradle");
  await writeFile(join(dir, "settings.gradle"), "rootProject.name = 'ShulkerPacks'\n");
  await writeFile(join(dir, "build.gradle"), [
    "plugins { id 'java' }",
    "repositories { mavenCentral(); maven { url = 'https://repo.papermc.io/repository/maven-public/' } }",
    `dependencies { compileOnly ${api} }`,
    "jar { archiveFileName = 'ShulkerPacks.jar' }",
    "tasks.withType(JavaCompile).configureEach { options.release = 25; options.encoding = 'UTF-8' }",
    "",
  ].join("\n"));
  await build(PLUGIN_DIR, "-p", dir);
  return join(dir, "build", "libs", "ShulkerPacks.jar");
}

/**
 * Línea de comandos del juego (ejecutable y argumentos), sin abrirlo: una sola invocación de Gradle sirve para
 * lanzar después `java` las veces que haga falta.
 */
export async function clientCommand(baritone: string, commandFile: string, ...args: string[]): Promise<string[]> {
  await build(CLIENT_DIR, "benchClientCommand", `-PbaritoneJar=${baritone}`, `-PcommandFile=${commandFile}`, ...args);
  return JSON.parse(await readFile(commandFile, "utf8")) as string[];
}

/** Deja `bench-probe` en el servidor, compilándolo antes salvo que ya lo esté. Debe llamarse antes de arrancarlo. */
export async function installPlugin(serverDir: string, compiled = false): Promise<void> {
  if (!compiled) await build(PLUGIN_DIR);
  await mkdir(join(serverDir, "plugins"), { recursive: true });
  await copyFile(join(PLUGIN_DIR, "build", "libs", "bench-probe.jar"), join(serverDir, "plugins", "bench-probe.jar"));
}

/** Sin sonido y con la distancia de dibujado mínima, para gastar poca memoria. */
const CLIENT_OPTIONS = { "soundCategory_master": "0.0", renderDistance: "2" };

/** Las del juego que solo mira: también en silencio, pero viendo de lejos. */
export const WATCHER_OPTIONS = { "soundCategory_master": "0.0", renderDistance: "8", maxFps: "60", enableVsync: "false", pauseOnLostFocus: "false", inactivityFpsLimit: '"minimized"' };

/** Fija las opciones del cliente de pruebas y conserva las demás. */
export async function configureClient(runDir: string, fixed: Readonly<Record<string, string>> = CLIENT_OPTIONS): Promise<void> {
  const path = join(runDir, "options.txt");
  const options = await readFile(path, "utf8").catch(() => readFile(join(CLIENT_DIR, "run", "options.txt"), "utf8")).catch(() => "");
  const others = options.split(/\r?\n/).filter((line) => line && !(line.split(":")[0]! in fixed));
  await mkdir(runDir, { recursive: true });
  await writeFile(path, [...others, ...Object.entries(fixed).map(([key, value]) => `${key}:${value}`), ""].join("\n"));
}
