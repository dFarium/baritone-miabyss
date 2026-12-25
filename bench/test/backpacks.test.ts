import assert from "node:assert/strict";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { backpackCommands, backpackProblems, installBackpacks, readPacks, type PackState } from "../src/backpacks.ts";

test("las mochilas van al final del inventario y cada una con su nombre", () => {
  const commands = backpackCommands("W2", 2);
  assert.equal(commands[0], 'item replace entity W2 inventory.18 with minecraft:shulker_box[custom_name="W2-1"]');
  assert.match(commands[1]!, /inventory\.19 .*"W2-2"/);
  assert.match(backpackCommands("W1", 9).at(-1)!, /inventory\.26 /);
});

test("lee nombre y contenido de las cajas que lleva un worker", async () => {
  const replies = async (command: string): Promise<string> => {
    if (command.startsWith("execute")) return /container\.(27|28) /.test(command) ? "Test passed. Count: 1" : "Test failed";
    const data = (value: string) => `W1 has the following entity data: ${value}`;
    if (command.endsWith('"minecraft:custom_name"')) return data(command.includes("27b") ? '"W1-1"' : '"W1-2"');
    if (command.includes("28b")) return "Found no elements matching x";
    if (command.endsWith('"minecraft:container"')) return data("[{...}]");
    if (!command.includes("{slot:0}")) return "Found no elements matching x";
    return data(command.endsWith(".id") ? '"minecraft:coal"' : "5");
  };
  assert.deepEqual(await readPacks("W1", replies, true), [
    { worker: "W1", name: "W1-1", empty: false, items: { "minecraft:coal": 5 } },
    { worker: "W1", name: "W1-2", empty: true, items: {} },
  ]);
});

const empty = (name: string): PackState => ({ worker: "W1", name, empty: true, items: {} });

test("con las mochilas vacías y menos viajes que sectores no hay motivos", () => {
  assert.deepEqual(backpackProblems({ each: 2, held: [empty("W1-1"), empty("W1-2")] }, ["W1"], 2, 3, 4), []);
});

test("se descarta por una caja que falta o llena, por viajar en cada sector o por no guardar", () => {
  const full: PackState = { worker: "W1", name: "W1-1", empty: false, items: { "minecraft:coal": 5 } };
  const motivos = backpackProblems({ each: 2, held: [full] }, ["W1"], 4, 0, 4);
  assert.equal(motivos.length, 4);
  assert.match(motivos.join("; "), /5 unidades.*0 mochilas W1-2.*4 viajes.*no se guardó/);
});

test("sin mochilas se quitan el plugin y el permiso que dejó la corrida anterior, y nada ajeno", async () => {
  const dir = await mkdtemp(join(tmpdir(), "mochilas-"));
  const jar = join(dir, "origen.jar");
  await writeFile(jar, "x");
  await installBackpacks(dir, jar);
  assert.match(await readFile(join(dir, "permissions.yml"), "utf8"), /shulkerpacks\.use: true/);
  await installBackpacks(dir, null);
  assert.equal(await readFile(join(dir, "permissions.yml"), "utf8"), "");
  await assert.rejects(readFile(join(dir, "plugins", "ShulkerPacks.jar")));
  await writeFile(join(dir, "permissions.yml"), "otro: {}\n");
  await installBackpacks(dir, null);
  assert.equal(await readFile(join(dir, "permissions.yml"), "utf8"), "otro: {}\n");
  await rm(dir, { recursive: true });
});
