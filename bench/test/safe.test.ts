import assert from "node:assert/strict";
import { test } from "node:test";
import type { ClientTick, ServerEvent } from "../src/metrics.ts";
import { nicheSite } from "../src/niche.ts";
import { evaluateSafety, inRoom, safeRoom, summonThreat, type SafetyData } from "../src/safe.ts";
import type { Box, Vec3 } from "../src/terrain.ts";

const box: Box = { min: { x: 448, y: 39, z: 0 }, max: { x: 479, y: 42, z: 15 } };
const cells = ({ min, max }: Box): string[] => {
  const found: string[] = [];
  for (let x = min.x; x <= max.x; x++) for (let y = min.y; y <= max.y; y++) for (let z = min.z; z <= max.z; z++) found.push(`${x} ${y} ${z}`);
  return found;
};
const key = ({ x, y, z }: Vec3) => `${x} ${y} ${z}`;

test("el cuarto seguro no toca el nicho ni lo empotrado en sus paredes, y tiene un sitio por worker", () => {
  const niche = nicheSite(box, 2, true, true, true);
  const used = new Set([...niche.carve.flatMap(cells), ...[niche.table!.chest, niche.tools!.chest].map(key)]);
  for (const workers of [1, 2, 5]) {
    const safe = safeRoom(box, workers);
    const room = new Set(cells(safe.room));
    assert.equal(safe.stands.length, workers);
    assert.equal(new Set(safe.stands.map(key)).size, workers);
    assert.ok(safe.stands.every((stand) => room.has(key(stand))));
    // Cerrado: entre la sala y todo lo demás solo está la puerta.
    for (const cell of room) {
      const [x, y, z] = cell.split(" ").map(Number) as [number, number, number];
      for (const [dx, dz] of [[1, 0], [-1, 0], [0, 1], [0, -1]] as const) {
        const side = `${x + dx} ${y} ${z + dz}`;
        assert.ok(room.has(side) || !used.has(side));
      }
    }
    assert.ok(cells({ min: box.min, max: box.max }).every((cell) => !room.has(cell)));
    assert.equal(safe.setup.length, 2);
  }
});

const tick = (ms: number, extra: Partial<ClientTick> = {}): ClientTick =>
  ({ tNanos: 0, onGround: true, haste: 2, destroying: false, activity: "", sent: 0, ms, ...extra });
const broke = (player: string, ms: number): ServerEvent => ({ type: "break", pos: [448, 39, 0], player, ms });
const safe = safeRoom(box, 1);
const data = (extra: Partial<SafetyData> = {}): SafetyData => ({ room: safe.room, threat: { from: 1_000, to: 21_000 }, doorClosed: null, death: null, ...extra });
const sheltered: [number, number, number] = [safe.stands[0]!.x + 0.5, box.min.y, safe.stands[0]!.z + 0.5];

test("una amenaza se supera con una retirada rápida, sin roturas, hasta el cuarto y tras la calma", () => {
  const ticks = [tick(1_300, { safety: { retreat: "silkfang" } }), tick(5_000, { pos: sheltered }), tick(36_000, { safety: { back: true } })];
  const good = evaluateSafety("amenaza", data(), [{ name: "W1", ticks }], [broke("W1", 900), broke("W1", 37_000)], [], 500);
  assert.deepEqual(good.motivos, []);
  assert.deepEqual(good.metrics, { retiradas: 1, muertes: 0, segundosRetirado: 34.7 });
  const bad = evaluateSafety("amenaza", data(), [{ name: "W1", ticks: [tick(2_500, { safety: { retreat: "silkfang" } }), tick(9_000, { safety: { back: true } })] }],
    [broke("W1", 4_000)], [], 500);
  assert.equal(bad.motivos.length, 4);
  assert.ok(inRoom(safe.room, sheltered));
});

test("con un mob inofensivo no se retira y sigue rompiendo", () => {
  const workers = [{ name: "W1", ticks: [tick(2_000)] }];
  assert.deepEqual(evaluateSafety("inofensivo", data(), workers, [broke("W1", 3_000)], [], 500).motivos, []);
  assert.equal(evaluateSafety("inofensivo", data(), [{ name: "W1", ticks: [tick(2_000, { safety: { retreat: "x" } })] }],
    [broke("W1", 1_500)], [], 500).motivos.length, 1);
});

test("tras la muerte no rompe ni recibe trabajo, otro termina y queda en el cuarto", () => {
  const death = { worker: "W1", sheltered: true, reactivated: true, events: 1 };
  const workers = [{ name: "W1", ticks: [tick(5_000, { safety: { died: { cause: "kill", x: 1, y: 2, z: 3 } } })] }, { name: "W2", ticks: [] }];
  assert.deepEqual(evaluateSafety("muerte", data({ threat: null, death }), workers, [broke("W2", 8_000)], [{ worker: "W1", from: 100 }], 500).motivos, []);
  const bad = evaluateSafety("muerte", data({ threat: null, death: { ...death, sheltered: false, reactivated: false, events: 2 } }),
    workers, [broke("W1", 8_000)], [{ worker: "W1", from: 9_000 }], 500);
  assert.equal(bad.motivos.length, 6);
});

test("sin --seguro no añade nada", () => {
  assert.deepEqual(evaluateSafety("ninguna", null, [], [], [], 500), { motivos: [], metrics: {} });
});

test("el mob de prueba aparece sobre el worker con su modelo", () => {
  assert.match(summonThreat([10.5, 39, 3.5], "modelengine:silkfang/body"), /^summon minecraft:item_display 10\.50 45\.00 3\.50 .*"minecraft:item_model":"modelengine:silkfang\/body"/);
});
