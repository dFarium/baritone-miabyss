import assert from "node:assert/strict";
import { test } from "node:test";
import { fillerCommands, nicheSite } from "../src/niche.ts";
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
