import assert from "node:assert/strict";
import { test } from "node:test";
import type { ClientTick, ServerEvent } from "../src/metrics.ts";
import { nicheSite } from "../src/niche.ts";
import { orchestratedTerrain } from "../src/orchestrated.ts";
import { evaluateSupplies, foodChestCommands, potionChestCommands, ROTTEN_COUNT, type SuppliesData } from "../src/supplies.ts";

const { box } = orchestratedTerrain(2, 1, 5);

const tick = (ms: number, extra: Partial<ClientTick> = {}): ClientTick =>
  ({ tNanos: ms, onGround: true, haste: 2, destroying: false, activity: "pica", sent: 0, ms, food: 18, health: 20, ...extra });
const broke = (ms: number): ServerEvent => ({ type: "break", state: "minecraft:stone", pos: [450, 40, 3], player: "W1", ms, cancelled: false });
const counts = { potions: 0, trapPotions: 0, bread: 0, rotten: 0, bottles: 0 };
const data: SuppliesData = {
  potions: 2, food: 4,
  inHand: { ...counts, potions: 1, bread: 3 },
  inChests: { ...counts, trapPotions: 1, rotten: ROTTEN_COUNT, bottles: 1 },
};
const ticks = [tick(0, { haste: 0, food: 10 }), tick(100, { consume: { drank: 1 } }), tick(200, { consume: { ate: 1 } }), tick(900)];
const breaks = [50, 150, 300, 400, 500, 600].map(broke);
const run = (d: SuppliesData, t: readonly ClientTick[] = ticks) => evaluateSupplies(d, [{ name: "W1", ticks: t }], breaks);

test("una corrida con pociones y pan que cuadra no tiene motivos", () => {
  const { metrics, motivos } = run(data);
  assert.deepEqual(motivos, []);
  assert.deepEqual(metrics, { pociones: 1, bloquesPorPocion: 5, comidas: 1, hambreMinima: 10 });
});

test("se descarta por trampas tocadas, cuentas que no cuadran, poca prisa, hambre o muerte", () => {
  const bad = run({ ...data, inHand: { ...data.inHand, trapPotions: 1, rotten: 1 }, inChests: { ...data.inChests, bottles: 0 } },
    [tick(0, { food: 5 }), tick(100, { consume: { drank: 1 } }), tick(120, { haste: 0, health: 0, food: 9 })]);
  for (const expected of [/trampa/, /botellas/, /podrida/, /pan: /, /no se comió/, /hambre bajó a 5/, /terminó con el hambre en 9/, /con prisa/, /murió/]) {
    assert.ok(bad.motivos.some((m) => expected.test(m)), String(expected));
  }
});

test("sin pociones hace falta un aviso y solo uno", () => {
  const none: SuppliesData = { potions: 0, food: null, inHand: counts, inChests: { ...counts, trapPotions: 1 } };
  const warned = tick(100, { haste: 0, consume: { missing: "potion" } });
  assert.deepEqual(run(none, [warned]).motivos, []);
  assert.equal(run(none, [warned, warned]).motivos.length, 1);
  assert.equal(run(none, [tick(0, { haste: 0 })]).motivos.length, 1);
});

test("los cofres de consumibles van con la trampa primero, sin tocar el área ni los demás", () => {
  const niche = nicheSite(box, 2, false, true, true, ["potions", "food"]);
  const cells = [niche.table!, niche.tools!, niche.potions!, niche.food!].map(({ chest }) => `${chest.x} ${chest.z}`);
  assert.equal(new Set(cells).size, 4);
  assert.ok([niche.potions!, niche.food!].every(({ chest }) => chest.z < box.min.z));
  assert.ok(potionChestCommands(niche.potions!, 2)[0]!.includes('bench:"trap"'));
  assert.equal(potionChestCommands(niche.potions!, 2).length, 3);
  assert.deepEqual(foodChestCommands(niche.food!, 70).map((c) => c.split(" container.")[1]),
    [`0 with minecraft:rotten_flesh ${ROTTEN_COUNT}`, "1 with minecraft:bread 64", "2 with minecraft:bread 6"]);
});
