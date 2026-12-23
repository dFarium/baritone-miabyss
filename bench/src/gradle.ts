import { spawn, type ChildProcess } from "node:child_process";
import { copyFile, mkdir } from "node:fs/promises";
import { dirname, join } from "node:path";
import { BENCH_DIR, SERVER_DIR } from "./config.ts";
import { findJava } from "./server.ts";

const REPO = join(BENCH_DIR, "..");
export const PROBE_DIR = join(REPO, "mining-probe");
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

/** Compila `bench-probe` y lo deja en el servidor. Debe llamarse antes de arrancarlo. */
export async function installPlugin(): Promise<void> {
  const build = await gradle(PLUGIN_DIR, "build");
  if (await build.exit !== 0) throw new Error(`bench-probe no compila:\n${build.output().slice(-4_000)}`);
  await mkdir(join(SERVER_DIR, "plugins"), { recursive: true });
  await copyFile(join(PLUGIN_DIR, "build", "libs", "bench-probe.jar"), join(SERVER_DIR, "plugins", "bench-probe.jar"));
}
