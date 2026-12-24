import assert from "node:assert/strict";
import { test } from "node:test";
import { collectedFrom, depositTrips, depotSite, evaluateDeposit, type DepositData } from "../src/depot.ts";
import type { ClientTick, ServerEvent } from "../src/metrics.ts";
import { strips } from "../src/team.ts";
import type { Box } from "../src/terrain.ts";

const strip = strips(1)[0]!;
const site = depotSite(strip);
const carved = (x: number, y: number, z: number) => site.carve.some(({ min, max }: Box) =>
  x >= min.x && x <= max.x && y >= min.y && y <= max.y && z >= min.z && z <= max.z);
/** Aire: lo tallado y lo que está por encima de la superficie. */
const open = (x: number, y: number, z: number) => y > strip.max.y || carved(x, y, z);

test("la rampa sube de uno en uno, con 2 de ancho, 3 libres y suelo debajo", () => {
  const floor = strip.min.y;
  const top = strip.max.y + 1;
  // Altura de los pies en cada x, del rellano a la superficie.
  const feet = [floor, floor, floor + 1, floor + 2, floor + 3, floor + 4, top];
  for (const [i, y] of feet.slice(0, -1).entries()) {
    const x = strip.min.x + i;
    for (const z of [strip.min.z - 3, strip.min.z - 2]) {
      for (let h = 0; h < 3; h++) assert.ok(open(x, y + h, z), `libre ${x} ${y + h} ${z}`);
      assert.ok(!open(x, y - 1, z), `suelo ${x} ${y - 1} ${z}`);
    }
  }
  assert.equal(feet.at(-1), top);
  assert.ok(feet.every((y, i) => i === 0 || y - feet[i - 1]! <= 1));
});

test("no toca el área y solo se comunica con ella por la puerta", () => {
  for (const { max } of site.carve) assert.ok(max.z < strip.min.z);
  const door = strip.min.x + 1;
  for (let x = strip.min.x; x <= strip.max.x; x++) {
    for (let y = strip.min.y; y <= strip.max.y; y++) assert.equal(carved(x, y, strip.min.z - 1), x === door && y < strip.min.y + 3);
  }
  assert.deepEqual(site.openings, [[door, -1]]);
});

test("el cofre doble está en la superficie y se abre desde la casilla de al lado", () => {
  assert.deepEqual(site.chest, { x: 456, y: 63, z: -2 });
  assert.deepEqual(site.stand, { x: 455.5, y: 63, z: -1.5 });
  assert.equal(site.setup.length, 2);
  assert.throws(() => depotSite({ min: { ...strip.min, y: 30 }, max: strip.max }));
});

/** Un viaje: ida, dos ticks de traspaso y vuelta. */
const trip = (reason: string, free: number): Partial<ClientTick>[] => [
  { state: "NAVIGATING", deposit: { reason, free } }, { state: "NAVIGATING" }, { state: "DEPOSITING" }, { state: "DEPOSITING" },
  { state: "DEPOSITING", deposit: { stacks: 20 } }, { state: "NAVIGATING" }, { state: "NAVIGATING" }, { state: "MINING" },
];
const timeline = (...parts: Partial<ClientTick>[][]): ClientTick[] => parts.flat().map((t, i) => ({
  tNanos: (i + 1) * 5e7, onGround: true, haste: 2, destroying: false, activity: "pica", sent: 2, state: "MINING", pos: [0, 0, 0], ...t,
}));
const picked = (item: string, amount: number): ServerEvent => ({ type: "pickup", pos: [0, 0, 0], item, amount, player: "W1" });

const data: DepositData = {
  ticks: timeline([{}], trip("sector", 12), [{}], trip("sector", 13)),
  server: [picked("minecraft:cobblestone", 200), picked("minecraft:coal", 30)],
  given: {}, inventory: { "minecraft:cobblestone": 64, "minecraft:netherite_pickaxe": 1 },
  deposited: { "minecraft:cobblestone": 136, "minecraft:coal": 30 },
  sectors: 2, full: false,
};

test("separa ida, traspaso y vuelta de cada viaje", () => {
  const ok = evaluateDeposit(data);
  assert.deepEqual(ok.motivos, []);
  assert.deepEqual(ok.deposito.viajes[0], { motivo: "sector", libres: 12, ida: 0.1, traspaso: 0.1, vuelta: 0.15, montones: 20, paquetesPorSegundo: 40 });
  assert.equal(ok.deposito.viajes.length, 2);
});

test("lo que no cuadra, la reserva o el pico que faltan invalidan", () => {
  const bad = evaluateDeposit({ ...data, inventory: { "minecraft:cobblestone": 4 }, deposited: { "minecraft:cobblestone": 195, "minecraft:coal": 30 } });
  assert.deepEqual(bad.motivos, [
    "minecraft:cobblestone: entregado + inventario = 199, recogido + dado = 200",
    "quedan 4 de piedra de reserva, de 64", "falta el pico",
  ]);
});

test("la tierra dada cuenta como entregada pero no como recogida", () => {
  const dirt = { "minecraft:dirt": 1408 };
  const full = { ...data, given: dirt, deposited: { ...data.deposited, ...dirt }, full: true, ticks: timeline(trip("lleno", 3), trip("sector", 20), trip("sector", 20)) };
  assert.deepEqual(evaluateDeposit(full).motivos, []);
  assert.deepEqual(collectedFrom(full.inventory, full.deposited, dirt), { "minecraft:cobblestone": 200, "minecraft:coal": 30 });
  assert.deepEqual(evaluateDeposit({ ...full, ticks: data.ticks }).motivos, ["no hubo un viaje por inventario lleno"]);
});

test("un viaje cortado queda a medias y lo completa el siguiente con el mismo motivo", () => {
  const cut = trip("sector", 12).slice(0, 4);
  const ticks = timeline(cut, trip("sector", 30), trip("sector", 13));
  assert.deepEqual(evaluateDeposit({ ...data, ticks, cutAt: 4 }).motivos, []);
  const [half, rest] = depositTrips(ticks, 4);
  assert.deepEqual([half!.montones, half!.vuelta, rest!.montones], [null, null, 20]);
  assert.deepEqual(evaluateDeposit({ ...data, ticks }).motivos, ["1 viajes sin terminar"]);
  assert.deepEqual(evaluateDeposit({ ...data, ticks: timeline(trip("sector", 12)) }).motivos, ["solo 1 viajes de fin de sector completos, de 2"]);
});
