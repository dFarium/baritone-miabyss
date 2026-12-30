// `npm run comprueba-grabacion -- <carpeta>`: de una corrida, o de una sesión con varias.
import { readdir } from "node:fs/promises";
import { join, resolve } from "node:path";
import { checkRecording, describe } from "./check-recording.ts";

const given = process.argv[2];
if (!given) {
  console.error("Uso: npm run comprueba-grabacion -- <carpeta de la corrida o de la sesión>");
  process.exit(2);
}
const folder = resolve(given);
const recorded = async (dir: string) => (await readdir(dir)).some((f) => /^(grabacion-|client-ticks-).*\.jsonl(\.gz)?$/.test(f));
const runs = await recorded(folder) ? [folder] : [];
if (runs.length === 0) {
  for (const entry of await readdir(folder, { withFileTypes: true })) {
    if (entry.isDirectory() && await recorded(join(folder, entry.name))) runs.push(join(folder, entry.name));
  }
}
if (runs.length === 0) {
  console.error(`${folder}: no hay ninguna grabación`);
  process.exit(2);
}
let failed = false;
for (const run of runs) {
  const report = await checkRecording(run);
  failed ||= !report.ok;
  console.log(`${run}\n${describe(report)}`);
}
process.exit(failed ? 1 : 0);
