import assert from "node:assert/strict";
import { test } from "node:test";
import { rampBoxes, rampCells, rampNiche } from "../src/ramp.ts";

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
