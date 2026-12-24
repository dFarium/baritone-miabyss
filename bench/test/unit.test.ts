import assert from "node:assert/strict";
import { test } from "node:test";
import { toxicsFor } from "../src/network.ts";
import { decodePackets, encodePacket } from "../src/rcon.ts";
import { frameLength, varInt } from "../src/rtt.ts";
import { median, percentile } from "../src/stats.ts";
import { generateOres, parseTest, REFERENCE_DZ, split, TERRAINS, volume } from "../src/terrain.ts";

test("RCON: conserva los paquetes partidos entre fragmentos", () => {
  const data = Buffer.concat([encodePacket(1, 0, "uno"), encodePacket(2, 0, "mañana")]);
  const first = decodePackets(data.subarray(0, data.length - 3));
  assert.deepEqual(first.packets.map((p) => p.body), ["uno"]);
  const second = decodePackets(Buffer.concat([first.rest, data.subarray(data.length - 3)]));
  assert.deepEqual(second.packets, [{ id: 2, type: 0, body: "mañana" }]);
  assert.equal(second.rest.length, 0);
});

test("VarInt y longitud de trama", () => {
  assert.deepEqual([...varInt(300)], [0xac, 0x02]);
  assert.equal(varInt(-1).length, 5);
  assert.equal(frameLength(Buffer.from([0xac])), null);
  assert.equal(frameLength(Buffer.from([2, 0])), null);
  assert.equal(frameLength(Buffer.from([2, 0, 0, 9])), 3);
});

test("la latencia de ida y vuelta suma lo pedido", () => {
  const toxics = toxicsFor({ rtt: 245, jitter: 21 });
  assert.equal(toxics.reduce((s, t) => s + t.attributes.latency, 0), 245);
  assert.equal(toxics.reduce((s, t) => s + t.attributes.jitter, 0), 21);
  assert.deepEqual(toxicsFor({ rtt: 0, jitter: 0 }), []);
});

test("split cubre la caja sin solapes y respeta el límite", () => {
  const box = { min: { x: -8, y: 50, z: -8 }, max: { x: 70, y: 70, z: 70 } };
  const parts = split(box);
  assert.ok(parts.every((p) => volume(p) <= 32_768));
  assert.equal(parts.reduce((s, p) => s + volume(p), 0), volume(box));
});

test("minerales deterministas, dentro de la caja y con la proporción pedida", () => {
  const { box } = TERRAINS.mineral;
  const ores = generateOres(box);
  assert.deepEqual(ores, generateOres(box));
  assert.notDeepEqual(ores, generateOres(box, 1));
  assert.equal(ores.length, Math.round(volume(box) * 0.09));
  assert.equal(new Set(ores.map((o) => JSON.stringify(o.pos))).size, ores.length);
  assert.ok(ores.every(({ pos }) => pos.x >= box.min.x && pos.x <= box.max.x && pos.y >= box.min.y && pos.y <= box.max.y));
});

test("terrenos del tamaño del diseño, con la referencia fuera de la zona restaurada", () => {
  assert.equal(volume(TERRAINS.piedra.box), 6912);
  assert.equal(volume(TERRAINS.sector.box), 768);
  assert.equal(volume(TERRAINS.profundo.box), 4335);
  for (const { box } of Object.values(TERRAINS)) assert.ok(box.min.z + REFERENCE_DZ > box.max.z + 8);
});

test("parseTest distingue éxito, fallo y error", () => {
  assert.equal(parseTest("Test passed. Count: 12"), 12);
  assert.equal(parseTest("Test failed"), null);
  assert.throws(() => parseTest("That position is not loaded"));
});

test("percentiles", () => {
  assert.equal(median([3, 1, 2]), 2);
  assert.equal(percentile([0, 10], 95), 9.5);
});
