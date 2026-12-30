// `npm run perfil -- <carpeta de sesión o de corrida>...`: imprime el perfil y lo guarda como perfil.json.
import { readdir, readFile, writeFile } from "node:fs/promises";
import { basename, join, resolve } from "node:path";
import type { ClientTick, ServerEvent } from "./metrics.ts";
import type { AssignmentRow } from "./orchestrated.ts";
import { profile, render, type RunInput } from "./profile.ts";

const TICKS = /^client-ticks-(.+?)(?:-\d+)?\.jsonl$/;

/** Un proceso matado puede dejar la última línea a medias: sin salto de línea final se descarta. */
async function jsonLines<T>(path: string): Promise<T[]> {
  const lines = (await readFile(path, "utf8")).split("\n");
  lines.pop();
  return lines.filter((l) => l.trim() !== "").map((l) => JSON.parse(l) as T);
}

const optional = <T>(pending: Promise<T>): Promise<T | null> => pending.catch((error: NodeJS.ErrnoException) => {
  if (error.code === "ENOENT") return null;
  throw error;
});

async function readRun(dir: string, name: string, files: readonly string[]): Promise<RunInput> {
  // Un worker reiniciado deja un segundo archivo (`-2`): es el mismo worker.
  const workers = new Map<string, ClientTick[]>();
  for (const file of files) {
    const worker = TICKS.exec(file)![1]!;
    workers.set(worker, (workers.get(worker) ?? []).concat(await jsonLines<ClientTick>(join(dir, file))));
  }
  const assignments = await optional(readFile(join(dir, "assignments.json"), "utf8"));
  return {
    name,
    workers: [...workers].sort(([a], [b]) => a.localeCompare(b, "es", { numeric: true }))
      .map(([worker, ticks]) => ({ name: worker, ticks: ticks.sort((a, b) => a.tNanos - b.tNanos) })),
    assignments: assignments === null ? null : JSON.parse(assignments) as AssignmentRow[],
    events: await optional(jsonLines<ServerEvent>(join(dir, "server-events.jsonl"))),
  };
}

/** Las corridas de una carpeta: ella misma si tiene ticks, o sus subcarpetas que los tengan. */
async function findRuns(folder: string): Promise<RunInput[]> {
  const entries = await readdir(folder, { withFileTypes: true });
  const own = entries.filter((e) => e.isFile() && TICKS.test(e.name)).map((e) => e.name);
  if (own.length > 0) return [await readRun(folder, basename(folder), own)];
  const runs: RunInput[] = [];
  for (const entry of entries.filter((e) => e.isDirectory()).sort((a, b) => a.name.localeCompare(b.name))) {
    const dir = join(folder, entry.name);
    const files = (await readdir(dir)).filter((f) => TICKS.test(f));
    // La hora de la sesión basta para distinguirlas; el nombre entero no cabe en una tabla.
    if (files.length > 0) runs.push(await readRun(dir, `${basename(folder).slice(0, 19)}/${entry.name}`, files));
  }
  return runs;
}

// `npm run` cambia a `bench/`: las rutas se toman desde donde se llamó o desde aquí.
const folders = process.argv.slice(2).map((f) => resolve(f));
if (folders.length === 0) {
  console.error("Uso: npm run perfil -- <carpeta de la corrida>...");
  process.exit(1);
}
const runs: RunInput[] = [];
for (const folder of folders) {
  const found = await findRuns(folder);
  if (found.length === 0) console.error(`Aviso: ${folder} no tiene ningún client-ticks-*.jsonl`);
  runs.push(...found);
}
if (runs.length === 0) process.exit(1);
const result = profile(runs);
await writeFile(join(folders[0]!, "perfil.json"), JSON.stringify(result, null, 2) + "\n");
process.stdout.write(render(result));
