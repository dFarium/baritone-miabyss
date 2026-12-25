import assert from "node:assert/strict";
import { test } from "node:test";
import { DURABILITY, durability, pickItem, pickProblems, readPick, startDamage, toolChestCommands, TRAP_DAMAGE, type PicksData } from "../src/picks.ts";

const chest = { chest: { x: 1, y: 2, z: 3 }, stand: { x: 2, y: 2, z: 3 } };

test("los daños caen donde deben respecto a los umbrales del mod", () => {
  const left = (damage: number) => durability({ type: "silk", damage });
  for (const damage of Object.values(startDamage(true))) assert.ok(left(damage) > 10);
  assert.ok(left(TRAP_DAMAGE) > 5 && left(TRAP_DAMAGE) < 10);
  assert.equal(left(DURABILITY), 0);
});

test("en el cofre van primero los dañados y después los nuevos", () => {
  const commands = toolChestCommands(chest, 1);
  assert.equal(commands.length, 4);
  assert.equal(commands[0], `item replace block 1 2 3 container.0 with ${pickItem("silk", TRAP_DAMAGE)}`);
  assert.ok(commands[3]!.includes("damage=0,enchantments={fortune:3"));
  assert.equal(toolChestCommands(chest, 0).length, 2);
});

test("lee un pico aunque data get recorte sus componentes", async () => {
  // Como responde el servidor 26.3: lo anidado llega como {"..."}.
  const item = '{Slot: 0b, id: "minecraft:netherite_pickaxe", count: 1, components: {"..."}}';
  const server = (replies: Record<string, string>) => async (command: string) =>
    replies[command] === undefined ? "Found no elements matching " + command : `W1 has the following entity data: ${replies[command]}`;
  assert.deepEqual(await readPick("q", server({ q: item, 'q.components."minecraft:damage"': "1830",
    'q.components."minecraft:enchantments"': '{"minecraft:silk_touch": 1, "minecraft:efficiency": 5}' })), { type: "silk", damage: 1830 });
  assert.deepEqual(await readPick("q", server({ q: item, 'q.components."minecraft:enchantments"': '{"minecraft:fortune": 3}' })), { type: "fortune", damage: 0 });
  assert.equal(await readPick("q", server({ q: '{id: "minecraft:cobblestone", count: 64}' })), null);
  assert.equal(await readPick("q", server({})), null);
  await assert.rejects(readPick("q", async () => "No entity was found"));
});

test("picos rotos, trampas tomadas, gastados de más y sin cambios", () => {
  const good: PicksData = {
    traps: 1, given: { silk: 3, fortune: 3 }, waited: null,
    held: [{ type: "silk", damage: 300 }, { type: "fortune", damage: 20 }],
    chest: (["silk", "fortune"] as const).flatMap((type) => [{ type, damage: TRAP_DAMAGE }, { type, damage: 1830 }]),
  };
  assert.deepEqual(pickProblems(good, 2), []);
  const bad = pickProblems({ ...good, held: [{ type: "silk", damage: 1990 }], chest: good.chest.slice(1) }, 0);
  for (const text of ["picos silk: había 3 y quedan 2", "picos fortune: había 3 y quedan 2", "se tomó un pico silk", "gastados de más", "no se cambió"]) {
    assert.ok(bad.some((m) => m.includes(text)), `${text}: ${bad.join("; ")}`);
  }
});
