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
