import assert from "node:assert/strict";
import { test } from "node:test";
import { orchestratedTerrain } from "../src/orchestrated.ts";
import { inBox, wallCells, wallsSite } from "../src/walls.ts";

const { box } = orchestratedTerrain(1, 1, 5);

test("la pared son las cuatro caras y el suelo, sin techo ni accesos", () => {
  const cells = wallCells(box);
  assert.equal(cells.length, 4 * 16 * 5 + 16 * 16);
  assert.ok(cells.every((c) => !inBox(box, c) && c.y <= box.max.y));
  const door = { min: { x: 448, y: box.min.y, z: -1 }, max: { x: 450, y: box.min.y + 2, z: -1 } };
  assert.equal(wallCells(box, [door]).length, cells.length - 9);
});

test("la prueba pone los casos fuera del área, lejos del nicho y con el terreno restaurable", () => {
  const { setup, mustBreak, plugged } = wallsSite(box);
  assert.equal(mustBreak.length, 14);
  assert.equal(new Set(setup.map((c) => c.split(" ").slice(1, 4).join(" "))).size, setup.length);
  for (const command of setup) {
    const [, x, y, z] = command.split(" ").map(Number) as [number, number, number, number];
    assert.ok(!inBox(box, { x, y, z }), command);
    assert.ok(x >= box.min.x - 8 && x <= box.max.x + 8 && z >= box.min.z - 8 && z <= box.max.z + 8 && y <= box.max.y, command);
    if (z === box.min.z - 1) assert.ok(x > box.min.x + 11, command);
  }
  assert.equal(plugged.length, 2);
});
