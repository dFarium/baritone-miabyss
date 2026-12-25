import assert from "node:assert/strict";
import { test } from "node:test";
import { fillerCommands, LAVA_GAP, nicheSite } from "../src/niche.ts";
import { orchestratedTerrain } from "../src/orchestrated.ts";
import type { Vec3 } from "../src/terrain.ts";

const { box } = orchestratedTerrain(1, 1, 5);

test("el nicho queda fuera del área, al nivel del piso y con una puerta de 3 x 3 al sector 0,0", () => {
  const { carve, chests } = nicheSite(box, 3);
  const [room, door] = carve;
  for (const part of carve) {
    assert.ok(part.max.z < box.min.z, "no toca el área");
    assert.deepEqual([part.min.y, part.max.y], [box.min.y, box.min.y + 2]);
  }
  assert.deepEqual([door!.min.x, door!.max.x, door!.min.z, door!.max.z], [448, 450, -1, -1]);
  assert.equal(room!.max.z, -2);
  const inRoom = (p: Vec3) => p.x >= room!.min.x && p.x <= room!.max.x && p.z >= room!.min.z && p.z <= room!.max.z;
  assert.ok(chests.every((c) => c.halves.every(inRoom) && inRoom(c.stand)));
  assert.deepEqual(chests.map((c) => c.category), ["stone", "stone", "stone", "valuables", "valuables", "valuables"]);
  assert.equal(new Set(chests.flatMap((c) => c.halves.map((p) => p.x))).size, 12);
  assert.ok(chests.every((c) => c.stand.x === c.halves[0].x && c.stand.z === c.halves[0].z + 1));
});

test("el relleno deja las casillas pedidas y el número de cofres está acotado", () => {
  const [chest] = nicheSite(box, 1).chests;
  assert.equal(fillerCommands(chest!).length, 54);
  const partial = fillerCommands(chest!, 2);
  assert.equal(partial.length, 52);
  assert.ok(partial.at(-1)!.endsWith("container.24 with minecraft:dirt 64"));
  assert.throws(() => nicheSite(box, 0));
  assert.throws(() => nicheSite(box, 4));
});

test("la mesa de trabajo va empotrada en la pared del oeste, junto a su sitio y lejos de la lava", () => {
  assert.equal(nicheSite(box, 1).table, undefined);
  const { carve, setup, table, lava } = nicheSite(box, 1, true, true);
  const { chest, stand } = table!;
  assert.deepEqual([stand.x - chest.x, stand.y - chest.y, stand.z - chest.z], [1, 0, 0]);
  const open = (p: Vec3) => carve.some(({ min, max }) => p.x >= min.x && p.x <= max.x && p.y >= min.y && p.y <= max.y && p.z >= min.z && p.z <= max.z);
  assert.ok(open(stand) && !open(chest) && chest.z < box.min.z, "se llega a su lado sin tocar el área");
  assert.ok(Math.abs(lava!.chest.x - chest.x) >= LAVA_GAP);
  assert.equal(setup[0], `setblock ${chest.x} ${chest.y} ${chest.z} minecraft:crafting_table`);
  assert.equal(setup.at(-1), `setblock ${lava!.chest.x} ${lava!.chest.y} ${lava!.chest.z} minecraft:lava`);
});

test("la estación de lava va al este, a 4 de los cofres, con roca a los lados y detrás y la lava lo último", () => {
  assert.equal(nicheSite(box, 1).lava, undefined);
  for (const n of [1, 2, 3]) {
    const { carve, chests, setup, lava } = nicheSite(box, n, true);
    const { chest, block, stand } = lava!;
    const carved = (x: number, y: number, z: number) => carve.some(({ min: a, max: b }) =>
      x >= a.x && x <= b.x && y >= a.y && y <= b.y && z >= a.z && z <= b.z);
    const lastHalf = Math.max(...chests.flatMap((c) => c.halves.map((p) => p.x)));
    assert.equal(chest.x - lastHalf, LAVA_GAP);
    assert.deepEqual([chest.y, chest.z], [box.min.y, chests[0]!.halves[0].z]);
    assert.deepEqual([block, stand], [{ ...chest, z: chest.z + 1 }, { ...chest, z: chest.z + 2 }]);
    for (const [dx, dz] of [[-1, 0], [1, 0], [0, -1]] as const) assert.ok(!carved(chest.x + dx, chest.y, chest.z + dz), "roca");
    for (const cell of [chest, block, stand]) for (let up = 0; up < 3; up++) assert.ok(carved(cell.x, cell.y + up, cell.z));
    // Se llega andando desde el último cofre por la fila de paso.
    for (let x = lastHalf; x <= stand.x; x++) assert.ok(carved(x, stand.y, stand.z) && carved(x, stand.y + 1, stand.z));
    assert.ok(carve.every((part) => part.max.z < box.min.z));
    assert.deepEqual(setup.slice(-2), [
      `setblock ${block.x} ${block.y} ${block.z} minecraft:stone`, `setblock ${chest.x} ${chest.y} ${chest.z} minecraft:lava`,
    ]);
  }
});

test("el cofre de picos va en la pared del oeste, con aire encima para que se abra", () => {
  assert.equal(nicheSite(box, 1).tools, undefined);
  const { carve, setup, tools, table } = nicheSite(box, 1, true, true, true);
  const { chest, stand } = tools!;
  const open = (p: Vec3) => carve.some(({ min, max }) => p.x >= min.x && p.x <= max.x && p.y >= min.y && p.y <= max.y && p.z >= min.z && p.z <= max.z);
  assert.ok(open(stand) && !open(chest) && open({ ...chest, y: chest.y + 1 }) && chest.z < box.min.z);
  assert.notDeepEqual(chest, table!.chest);
  assert.ok(setup.includes(`setblock ${chest.x} ${chest.y} ${chest.z} minecraft:chest[facing=east]`));
});

test("con todo a la vez caben también las pociones y la comida, cada cofre con aire encima", () => {
  const { carve, table, tools, potions, food } = nicheSite(box, 3, true, true, true, ["potions", "food"]);
  const cells = [table!, tools!, potions!, food!].map(({ chest: { x, y, z } }) => `${x} ${y} ${z}`);
  assert.equal(new Set(cells).size, 4);
  for (const { chest: { x, y, z } } of [tools!, potions!, food!]) {
    assert.ok(!cells.includes(`${x} ${y + 1} ${z}`));
    assert.ok(carve.some(({ min, max }) => x >= min.x && x <= max.x && y + 1 >= min.y && y + 1 <= max.y && z >= min.z && z <= max.z));
  }
});
