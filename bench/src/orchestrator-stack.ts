/** Un PostgreSQL temporal y propio, y el orquestador compilado, ambos solo en 127.0.0.1. */
import { execFile, spawn, spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { rmSync } from "node:fs";
import { mkdtemp, writeFile } from "node:fs/promises";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { promisify } from "node:util";
import { BENCH_DIR, HOST } from "./config.ts";
import { launch, waitUntilReady, type ManagedProcess } from "./process.ts";

const ORCHESTRATOR_PROJECT = join(BENCH_DIR, "..", "orchestrator", "src", "Orchestrator");
const PG_BIN = process.env.ORCHESTRATOR_TEST_PGBIN ?? "C:\\Program Files\\PostgreSQL\\19\\bin";
const DATABASE = "bench";
const run = promisify(execFile);

export async function freePort(): Promise<number> {
  const server = createServer();
  await new Promise<void>((resolve) => server.listen(0, HOST, resolve));
  const { port } = server.address() as { port: number };
  await new Promise((resolve) => server.close(resolve));
  return port;
}

export async function buildOrchestrator(): Promise<string> {
  await run("dotnet", ["build", ORCHESTRATOR_PROJECT, "-c", "Debug", "--nologo"], { maxBuffer: 16 * 1024 * 1024 })
    .catch((error: { stdout?: string }) => { throw new Error(`No compila el orquestador:\n${error.stdout?.slice(-4_000)}`); });
  return join(ORCHESTRATOR_PROJECT, "bin", "Debug", "net10.0", "Orchestrator.dll");
}

export interface Stack {
  readonly url: string;
  /** `127.0.0.1:puerto`, como lo pide el mensaje del cliente. */
  readonly address: string;
  /** Devuelve lo que responda `psql`, sin cabeceras. */
  query(sql: string): Promise<string>;
  api<T>(method: string, path: string, body?: unknown): Promise<T>;
  /** Mata el orquestador y lo vuelve a arrancar en el mismo puerto y sobre la misma base. */
  restart(): Promise<void>;
  /** Falla si el orquestador se cierra sin que se le pida. */
  readonly failed: Promise<never>;
  stop(): Promise<void>;
}

export async function startStack(dll: string, logDir: string): Promise<Stack> {
  const directory = await mkdtemp(join(tmpdir(), "orch-pg-bench-"));
  const data = join(directory, "data");
  const password = randomBytes(16).toString("hex");
  const pg = (program: string, args: string[]) => {
    // Sin tuberías: el servidor que arranca pg_ctl las heredaría y la llamada no terminaría.
    const result = spawnSync(join(PG_BIN, program), args, { stdio: "ignore", windowsHide: true, timeout: 60_000 });
    if (result.status !== 0) throw new Error(`${program} falló (${result.status ?? result.error?.message})`);
  };
  let running = false;
  const removeDatabase = () => {
    if (running) {
      running = false;
      spawnSync(join(PG_BIN, "pg_ctl"), ["stop", "-D", data, "-m", "immediate", "-w"], { stdio: "ignore", windowsHide: true, timeout: 30_000 });
    }
    rmSync(directory, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
  };
  // También si este proceso termina sin pasar por `stop`.
  process.once("exit", removeDatabase);

  const passwordFile = join(directory, "pw");
  await writeFile(passwordFile, password);
  pg("initdb", ["-D", data, "-U", "postgres", "-A", "scram-sha-256", `--pwfile=${passwordFile}`, "-E", "UTF8", "--locale=C", "--no-sync"]);
  rmSync(passwordFile);
  const pgPort = await freePort();
  running = true;
  pg("pg_ctl", ["start", "-D", data, "-w", "-l", join(directory, "server.log"), "-o", `-p ${pgPort} -h ${HOST} -c fsync=off`]);

  const psql = async (database: string, sql: string) => (await run(join(PG_BIN, "psql"),
    ["-h", HOST, "-p", String(pgPort), "-U", "postgres", "-d", database, "-v", "ON_ERROR_STOP=1", "-At", "-c", sql],
    { env: { ...process.env, PGPASSWORD: password, PGCLIENTENCODING: "UTF8" }, maxBuffer: 16 * 1024 * 1024, windowsHide: true })).stdout.trim();
  await psql("postgres", `CREATE DATABASE ${DATABASE}`);

  const port = await freePort();
  const url = `http://${HOST}:${port}`;
  const api = async <T>(method: string, path: string, body?: unknown): Promise<T> => {
    const response = await fetch(url + path, {
      method, signal: AbortSignal.timeout(10_000),
      ...body !== undefined && { headers: { "content-type": "application/json" }, body: JSON.stringify(body) },
    });
    if (!response.ok) throw new Error(`${method} ${path}: ${response.status} ${await response.text()}`);
    return await response.json() as T;
  };

  let orchestrator: ManagedProcess | null = null;
  let starts = 0;
  let fail: (error: Error) => void;
  const failed = new Promise<never>((_, reject) => { fail = reject; });
  failed.catch(() => undefined);
  const start = async () => {
    const log = join(logDir, `orchestrator${++starts > 1 ? `-${starts}` : ""}.log`);
    const env = {
      ...process.env, ORCHESTRATOR_PORT: String(port),
      ORCHESTRATOR_DB: `Host=${HOST};Port=${pgPort};Database=${DATABASE};Username=postgres;Password=${password}`,
    };
    const started = launch("dotnet", [dll], logDir, log, env);
    orchestrator = started;
    void started.exited.then(() => { if (orchestrator === started) fail(new Error(`el orquestador se cerró; ver ${log}`)); });
    await waitUntilReady("el orquestador", started, () => api("GET", "/workers"), 60_000, log);
  };
  const kill = async () => {
    const current = orchestrator;
    orchestrator = null;
    current?.child.kill();
    await current?.exited;
  };
  await start();

  return {
    url, address: `${HOST}:${port}`, api, failed,
    query: (sql) => psql(DATABASE, sql),
    async restart() {
      await kill();
      await start();
    },
    async stop() {
      await kill();
      process.off("exit", removeDatabase);
      removeDatabase();
    },
  };
}

/** `SimMain` de bench-client en lugar del juego, para ensayar el montaje. Su entrada abierta lo mantiene vivo. */
export function launchSim(java: string, classpath: string, args: readonly string[], onExit: () => void): { kill(): Promise<void>; output(): string } {
  const child = spawn(java, ["-Xmx64m", "-XX:+UseSerialGC", "-cp", classpath, "dev.benchclient.sim.SimMain", ...args],
    { stdio: ["pipe", "pipe", "pipe"], windowsHide: true });
  let output = "";
  let killed = false;
  const collect = (chunk: Buffer) => { output += chunk.toString(); };
  child.stdout.on("data", collect);
  child.stderr.on("data", collect);
  const exited = new Promise<void>((resolve) => child.once("close", () => { resolve(); if (!killed) onExit(); }));
  return {
    async kill() {
      killed = true;
      child.kill();
      await exited;
    },
    output: () => output,
  };
}
