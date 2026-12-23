import { readdir, readFile } from "node:fs/promises";
import { join } from "node:path";
import { parseProbe, summarize } from "./analyze.ts";

const INSTANCE = join(process.env.APPDATA ?? "", "PrismLauncher", "instances", "Mine In Abyss Modpack", "minecraft", "mining-probe");

/** Sin argumento, analiza el registro más reciente de la instancia de Prism. */
async function latest(): Promise<string> {
  const files = (await readdir(INSTANCE).catch(() => [])).filter((f) => f.endsWith(".jsonl")).sort();
  const last = files.at(-1);
  if (!last) throw new Error(`No hay registros en ${INSTANCE}`);
  return join(INSTANCE, last);
}

const file = process.argv[2] ?? await latest();
console.log(file);
const summary = summarize(parseProbe(await readFile(file, "utf8")));
console.dir({ ...summary, entidades: summary.entidades.map((e) => `${e.count} × ${e.signature}`) }, { depth: 6, maxArrayLength: 60, breakLength: 140 });
