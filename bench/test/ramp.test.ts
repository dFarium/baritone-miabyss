import assert from "node:assert/strict";
import { test } from "node:test";
import { rampBoxes, rampCells, rampFluids, rampNiche } from "../src/ramp.ts";

const box = { min: { x: 0, y: 40, z: 0 }, max: { x: 15, y: 44, z: 15 } };
/** Como la planea el orquestador por el norte: cinco peldaños en la primera fila. */
const steps = [44, 43, 42, 41, 40].map((y, x) => ({ x, y, z: -1 }));

test("cada peldaño despeja tres casillas y su apoyo cuenta como acceso", () => {
  assert.equal(rampCells(steps).length, 15);
  assert.deepEqual(rampBoxes(steps)[0], { min: { x: 0, y: 43, z: -1 }, max: { x: 0, y: 46, z: -1 } });
});

test("el nicho va al final de la rampa, hacia fuera, y sin tocar sus apoyos", () => {
  const niche = rampNiche(box, steps, 1);
  assert.deepEqual(niche.carve, [
    { min: { x: 2, y: 40, z: -5 }, max: { x: 5, y: 42, z: -3 } },
    { min: { x: 4, y: 40, z: -2 }, max: { x: 4, y: 42, z: -2 } },
  ]);
  assert.deepEqual(niche.chests.map((c) => [c.category, c.stand]), [
    ["stone", { x: 2, y: 40, z: -4 }], ["valuables", { x: 4, y: 40, z: -4 }],
  ]);
  // Un peldaño de la segunda fila justo encima del paso perdería su apoyo.
  assert.throws(() => rampNiche(box, [{ x: 4, y: 41, z: -2 }, ...steps.slice(-1)], 1), /apoyo/);
});

test("con rampa, la mesa de trabajo va en la pared contraria a la lava", () => {
  assert.equal(rampNiche(box, steps, 1).table, undefined);
  assert.deepEqual(rampNiche(box, steps, 1, true, true).table, { chest: { x: 1, y: 40, z: -3 }, stand: { x: 2, y: 40, z: -3 } });
  const west = rampNiche(box, steps.map((s) => ({ ...s, x: s.x + 11 })), 1, true, true);
  assert.ok(west.table!.chest.x - west.lava!.chest.x >= 4);
  assert.equal(west.table!.stand.x, west.table!.chest.x - 1);
});

test("la estación va al este de los cofres; si no cabe, al oeste; y si tampoco, se dice", () => {
  const east = rampNiche(box, steps, 1, true);
  assert.deepEqual(east.lava, { chest: { x: 9, y: 40, z: -5 }, block: { x: 9, y: 40, z: -4 }, stand: { x: 9, y: 40, z: -3 } });
  assert.deepEqual(east.carve.slice(-2), [
    { min: { x: 9, y: 40, z: -5 }, max: { x: 9, y: 42, z: -3 } },
    { min: { x: 6, y: 40, z: -4 }, max: { x: 8, y: 42, z: -3 } },
  ]);
  assert.equal(east.setup.at(-1), "setblock 9 40 -5 minecraft:lava");
  // La rampa termina al este del área: los cofres quedan contra ese lado.
  const west = rampNiche(box, steps.map((s) => ({ ...s, x: s.x + 11 })), 1, true);
  assert.equal(west.chests[0]!.halves[0].x, 12);
  assert.equal(west.lava!.chest.x, 8);
  assert.deepEqual(west.carve.at(-1), { min: { x: 9, y: 40, z: -4 }, max: { x: 11, y: 42, z: -3 } });
  // Con los cofres en medio del lado no hay hueco a ningún lado.
  assert.throws(() => rampNiche(box, steps.map((s) => ({ ...s, x: s.x + 4 })), 3, true), /no cabe/);
});

test("los casos de fluidos van en roca pegada a la rampa, de tres en tres peldaños", () => {
  const deep = { min: { x: 0, y: 29, z: 0 }, max: { x: 15, y: 44, z: 15 } };
  const long = Array.from({ length: 16 }, (_, x) => ({ x, y: 44 - x, z: -1 }));
  const found = rampFluids(deep, long);
  assert.deepEqual(found.setup, [
    "setblock 3 40 -1 minecraft:air",
    "setblock 6 39 -2 minecraft:water",
    "setblock 9 38 -1 minecraft:water",
    "setblock 12 33 -2 minecraft:lava",
    "setblock 15 32 -1 minecraft:lava",
  ]);
  assert.equal(found.sources.length, 4);
  assert.deepEqual(found.lava, found.sources.slice(2));
  // Por el sur, «al lado» es hacia el otro lado.
  assert.equal(rampFluids(deep, long.map((s) => ({ ...s, z: 16 }))).setup[1], "setblock 6 39 17 minecraft:water");
  assert.throws(() => rampFluids(deep, long.slice(1)), /--alto=16/);
  assert.throws(() => rampFluids(deep, long, [{ min: { x: 6, y: 39, z: -2 }, max: { x: 6, y: 39, z: -2 } }]), /agua al lado/);
});
