import { fork, spawnSync } from "node:child_process";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { freemem } from "node:os";
import { join } from "node:path";
import { createInterface } from "node:readline";
import { ensureArtifact } from "./artifacts.ts";
import { BARITONE, BENCH_DIR, flag } from "./config.ts";
import { buildAll } from "./gradle.ts";
import { aggregate, type Aggregate } from "./metrics.ts";
import { ensureServerJar, parseVariant } from "./variants.ts";

/**
 * Reparte las corridas de una fase entre varias parejas de servidor y cliente a la vez.
 * Cada pareja usa sus puertos y carpetas. Uso: --instancias=4, más las opciones de `bench-cli`.
 */
const count = Number(flag("instancias") ?? 4);
if (!Number.isInteger(count) || count < 1 || count > 8) throw new Error("--instancias debe estar entre 1 y 8");
const seed = flag("semilla") ?? String(Date.now() % 1_000_000);
const stamp = new Date().toISOString().slice(0, 16).replace(/[T:]/g, "-");
const variant = parseVariant(flag("variante") ?? "paper");
const suffix = variant.id === "paper" ? "" : `-${variant.id}`;
const session = join(BENCH_DIR, "runs", `${stamp}-${flag("fase") ?? "A"}${suffix}-x${count}`);
await mkdir(session, { recursive: true });

// Se compila una sola vez: los juegos abiertos bloquean los jars.
await buildAll(await ensureArtifact(BARITONE));
// Las descargas, también una sola vez: varios procesos a la vez escribirían el mismo `.tmp`.
await ensureServerJar(variant);
for (const { artifact } of variant.plugins) await ensureArtifact(artifact);

const shared = process.argv.slice(2).filter((a) => !/^--(instancias|semilla|ports|sesion|parte)=/.test(a));
let waiting = count;
let lowestFree = freemem();

const children = Array.from({ length: count }, (_, i) => fork(join(import.meta.dirname, "bench-cli.ts"), [
  ...shared, `--ports=${(i + 1) * 100}`, `--semilla=${seed}`, `--sesion=${session}`, `--parte=${i}/${count}`,
], { silent: true }));

/** Agotar la memoria afectaría a los demás programas del usuario: antes se cierra todo. */
const MIN_FREE = 1.5 * 2 ** 30;
let lowSeconds = 0;
const memory = setInterval(() => {
  const free = freemem();
  lowestFree = Math.min(lowestFree, free);
  lowSeconds = free < MIN_FREE ? lowSeconds + 1 : 0;
  if (lowSeconds < 5) return;
  clearInterval(memory);
  console.error(`Freno de memoria: quedan ${(free / 2 ** 30).toFixed(1)} GB libres. Se cierran todas las instancias.`);
  // Los juegos se cierran solos al perder el canal; servidores y simuladores cuelgan de cada proceso hijo.
  for (const child of children) spawnSync("taskkill", ["/PID", String(child.pid), "/T", "/F"]);
}, 1_000);

/** Nadie mide hasta que todos han arrancado: abrir un juego carga mucho la PC. */
const arrived = () => {
  if (--waiting > 0) return;
  console.log("Todas las instancias listas");
  for (const child of children) if (child.connected) child.send("adelante");
};

const codes = await Promise.all(children.map((child, i) => new Promise<number | null>((resolve) => {
  let ready = false;
  const once = () => { if (!ready) { ready = true; arrived(); } };
  child.once("message", once);
  for (const stream of [child.stdout!, child.stderr!]) {
    createInterface({ input: stream }).on("line", (line) => console.log(`(${i + 1}) ${line}`));
  }
  // Si una falla al arrancar, las demás siguen.
  child.once("exit", (code) => { once(); resolve(code); });
})));
clearInterval(memory);

const values = new Map<string, number[]>();
for (let i = 0; i < count; i++) {
  const text = await readFile(join(session, `resultados-${i}.json`), "utf8").catch(() => null);
  if (!text) continue;
  for (const { escenario, valores } of (JSON.parse(text) as { escenarios: Aggregate[] }).escenarios) {
    values.set(escenario, [...(values.get(escenario) ?? []), ...valores]);
  }
}
const table = [...values].map(([id, rates]) => aggregate(id, rates)).sort((a, b) => a.escenario.localeCompare(b.escenario));
console.table(table);
console.log(`Memoria libre mínima: ${(lowestFree / 2 ** 30).toFixed(1)} GB`);
await writeFile(join(session, "resultados.json"), JSON.stringify({ instancias: count, semilla: seed, escenarios: table }, null, 2));
const failed = codes.flatMap((code, i) => code === 0 ? [] : [i + 1]);
if (failed.length > 0) console.error(`Terminaron con error las instancias ${failed.join(", ")}`);
process.exit(failed.length === 0 ? 0 : 1);
