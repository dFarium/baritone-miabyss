import { spawn, type ChildProcess } from "node:child_process";
import { copyFile, mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { BENCH_DIR, OFFSET, SERVER_DIR } from "./config.ts";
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

/** Deja `bench-probe` en el servidor, compilándolo antes salvo que ya lo esté. Debe llamarse antes de arrancarlo. */
export async function installPlugin(compiled = false): Promise<void> {
  if (!compiled) await build(PLUGIN_DIR);
  await mkdir(join(SERVER_DIR, "plugins"), { recursive: true });
  await copyFile(join(PLUGIN_DIR, "build", "libs", "bench-probe.jar"), join(SERVER_DIR, "plugins", "bench-probe.jar"));
}

/** El cliente de pruebas arranca en silencio. Conserva las demás opciones. */
export async function muteClient(runDir: string): Promise<void> {
  const path = join(runDir, "options.txt");
  const options = await readFile(path, "utf8").catch(() => readFile(join(CLIENT_DIR, "run", "options.txt"), "utf8")).catch(() => "");
  const others = options.split(/\r?\n/).filter((line) => line && !line.startsWith("soundCategory_master:"));
  await mkdir(runDir, { recursive: true });
  await writeFile(path, [...others, "soundCategory_master:0.0", ""].join("\n"));
}
