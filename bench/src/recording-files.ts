/** Lo que el banco hace con las grabaciones de docs/20: las zonas, recoger y comprimir los archivos y el manifiesto. */
import { execFile } from "node:child_process";
import { createHash } from "node:crypto";
import { createReadStream, createWriteStream } from "node:fs";
import { readdir, readFile, rm, stat } from "node:fs/promises";
import { cpus, release, totalmem } from "node:os";
import { join } from "node:path";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { promisify } from "node:util";
import { createGzip } from "node:zlib";
import type { Box } from "./terrain.ts";

const run = promisify(execFile);

/** Alrededor del área se graban 16 bloques más por lado; del depósito y el cuarto, lo que se ve al abrirlos. */
const AREA_MARGIN = 16;
const SITE_MARGIN = 2;
/** Alturas del mundo de pruebas. */
const MIN_Y = -64, MAX_Y = 319;

const expand = ({ min, max }: Box, margin: number): Box => ({
  min: { x: min.x - margin, y: Math.max(MIN_Y, min.y - margin), z: min.z - margin },
  max: { x: max.x + margin, y: Math.min(MAX_Y, max.y + margin), z: max.z + margin },
});

const around = (boxes: readonly Box[]): Box => ({
  min: { x: Math.min(...boxes.map((b) => b.min.x)), y: Math.min(...boxes.map((b) => b.min.y)), z: Math.min(...boxes.map((b) => b.min.z)) },
  max: { x: Math.max(...boxes.map((b) => b.max.x)), y: Math.max(...boxes.map((b) => b.max.y)), z: Math.max(...boxes.map((b) => b.max.z)) },
});

/** Los comandos `/bench zona`: el área, el nicho del depósito y el cuarto seguro. */
export function zoneCommands(area: Box, depot: readonly Box[], room: Box | null): string[] {
  const zones = [expand(area, AREA_MARGIN), ...depot.length ? [expand(around(depot), SITE_MARGIN)] : [], ...room ? [expand(room, SITE_MARGIN)] : []];
  return zones.map(({ min, max }) => `bench zona ${min.x} ${min.y} ${min.z} ${max.x} ${max.y} ${max.z}`);
}

/** Comprime con flujos a `destino` y borra el original; false si no existe. */
export async function compress(source: string, destination: string): Promise<boolean> {
  if (!await stat(source).then(() => true, () => false)) return false;
  await pipeline(createReadStream(source), createGzip(), createWriteStream(destination));
  await rm(source);
  return true;
}

const PAGE = 200;

/** `reparto.jsonl.gz`, pidiendo la tabla por páginas: una corrida larga no cabe en una sola respuesta. */
export async function exportDispatch(query: (sql: string) => Promise<string>, project: number, destination: string): Promise<number> {
  let rows = 0;
  async function* lines() {
    yield JSON.stringify({ k: "cab", t: 0, v: 1, proyecto: project }) + "\n";
    for (let last = 0; ;) {
      const page = (await query(`SELECT id::text || E'\\t' || body::text FROM dispatch_log WHERE project_id = ${Number(project)} AND id > ${last}
        ORDER BY id LIMIT ${PAGE}`)).split("\n").filter(Boolean);
      for (const row of page) {
        const tab = row.indexOf("\t");
        last = Number(row.slice(0, tab));
        rows++;
        yield row.slice(tab + 1).trimEnd() + "\n";
      }
      if (page.length < PAGE) return;
    }
  }
  await pipeline(Readable.from(lines()), createGzip(), createWriteStream(destination));
  return rows;
}

const sha256 = async (path: string): Promise<string> => createHash("sha256").update(await readFile(path)).digest("hex");

/** Huellas de los jar que carga el servidor. */
export async function jarHashes(dir: string): Promise<Record<string, string>> {
  const hashes: Record<string, string> = {};
  for (const file of await readdir(dir).catch(() => [])) if (file.endsWith(".jar")) hashes[file] = await sha256(join(dir, file));
  return hashes;
}

/** Lo que no cambia en toda la sesión: el código y el equipo. */
export async function environment(repo: string, java: string): Promise<Record<string, unknown>> {
  const git = (...args: string[]) => run("git", args, { cwd: repo }).then((r) => r.stdout.trim(), () => null);
  const status = await git("status", "--porcelain");
  return {
    commit: await git("rev-parse", "HEAD"),
    cambiosSinGuardar: status === null ? null : status.split("\n").filter(Boolean),
    equipo: {
      cpu: cpus()[0]?.model, nucleos: cpus().length, ramGB: Math.round(totalmem() / 2 ** 30), so: release(), node: process.version,
      java: await run(java, ["-version"]).then((r) => r.stderr.trim().split("\n")[0], () => null),
    },
  };
}
