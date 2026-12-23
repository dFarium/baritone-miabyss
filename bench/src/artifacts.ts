import { createHash } from "node:crypto";
import { mkdir, readFile, rename, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { RUNTIME_DIR, type Artifact } from "./config.ts";

const sha256 = (data: Uint8Array): string => createHash("sha256").update(data).digest("hex");

/** Devuelve la ruta local del artefacto; lo descarga si falta. Nunca acepta un hash distinto. */
export async function ensureArtifact(artifact: Artifact): Promise<string> {
  const dir = join(RUNTIME_DIR, "artifacts");
  const path = join(dir, artifact.file);
  const existing = await readFile(path).catch(() => null);
  if (existing) {
    if (sha256(existing) !== artifact.sha256) {
      throw new Error(`Hash incorrecto en ${path}. Bórralo para volver a descargarlo.`);
    }
    return path;
  }
  console.log(`Descargando ${artifact.file}...`);
  const response = await fetch(artifact.url, { headers: { "User-Agent": "mining-bench/0.1" } });
  if (!response.ok) throw new Error(`Descarga de ${artifact.file}: HTTP ${response.status}`);
  const data = new Uint8Array(await response.arrayBuffer());
  if (sha256(data) !== artifact.sha256) throw new Error(`${artifact.file} no coincide con el hash fijado`);
  await mkdir(dir, { recursive: true });
  await writeFile(`${path}.tmp`, data);
  await rename(`${path}.tmp`, path);
  return path;
}
