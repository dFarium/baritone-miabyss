import { spawn, type ChildProcess } from "node:child_process";
import { openSync, closeSync } from "node:fs";
import { connect } from "node:net";
import { setTimeout as sleep } from "node:timers/promises";
import { HOST } from "./config.ts";

export function isPortOpen(port: number): Promise<boolean> {
  return new Promise((resolve) => {
    const socket = connect({ host: HOST, port });
    socket.once("connect", () => { socket.destroy(); resolve(true); });
    socket.once("error", () => resolve(false));
  });
}

export async function assertPortsFree(ports: readonly number[]): Promise<void> {
  for (const port of ports) {
    if (await isPortOpen(port)) {
      throw new Error(`El puerto ${port} ya está en uso. ¿Quedó abierto otro servidor o un "npm run up"?`);
    }
  }
}

export interface ManagedProcess { readonly child: ChildProcess; readonly exited: Promise<void> }

export function launch(command: string, args: readonly string[], cwd: string, logPath: string, env?: NodeJS.ProcessEnv): ManagedProcess {
  const log = openSync(logPath, "w");
  const child = spawn(command, args, { cwd, stdio: ["ignore", log, log], windowsHide: true, ...env && { env } });
  closeSync(log);
  // Si este proceso muere sin apagado ordenado, el hijo no debe quedar huérfano.
  const killChild = () => { child.kill(); };
  process.once("exit", killChild);
  const exited = new Promise<void>((resolve) => {
    child.once("exit", () => { process.off("exit", killChild); resolve(); });
    child.once("error", (error) => { console.error(`No se pudo iniciar ${command}: ${error.message}`); resolve(); });
  });
  return { child, exited };
}

/** Reintenta hasta que `probe` funcione; falla enseguida si el proceso termina. */
export async function waitUntilReady<T>(
  name: string, process: ManagedProcess, probe: () => Promise<T>, timeoutMs: number, logPath: string,
): Promise<T> {
  let dead = false;
  void process.exited.then(() => { dead = true; });
  const deadline = performance.now() + timeoutMs;
  for (;;) {
    try {
      return await probe();
    } catch (error) {
      if (dead) throw new Error(`${name} terminó al arrancar. Registro: ${logPath}`);
      if (performance.now() > deadline) throw new Error(`${name} no respondió a tiempo. Registro: ${logPath}`, { cause: error });
      await sleep(200);
    }
  }
}

/** Espera la salida; si no llega a tiempo, termina el proceso que lanzamos nosotros. */
export async function waitForExit(process: ManagedProcess, timeoutMs: number): Promise<boolean> {
  const clean = await Promise.race([
    process.exited.then(() => true),
    sleep(timeoutMs, false, { ref: false }),
  ]);
  if (!clean) { process.child.kill(); await process.exited; }
  return clean;
}
