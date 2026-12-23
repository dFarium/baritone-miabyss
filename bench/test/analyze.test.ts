import assert from "node:assert/strict";
import { test } from "node:test";
import { ackLatency, findFlickers, parseProbe, type ProbeEvent } from "../src/analyze.ts";

const STONE = "minecraft:stone";
const AIR = "minecraft:air";
const at = (ms: number, type: string, data: Record<string, unknown>): ProbeEvent => ({ type, tNanos: ms * 1e6, tick: 0, pos: [1, 2, 3], ...data });
const see = (ms: number, from: string, to: string, cause: string) => at(ms, "blockVisible", { from, to, cause });
const start = (ms: number, seq = 1) => at(ms, "action", { action: "START_DESTROY_BLOCK", seq });

test("A: confirmado antes de la actualización, sin reintento", () => {
  const [f, ...rest] = findFlickers([see(0, STONE, AIR, "PREDICTION"), start(0), see(245, AIR, STONE, "ACK"), see(295, STONE, AIR, "UPDATE")]);
  assert.equal(rest.length, 0);
  assert.equal(f?.kind, "A-visual");
  assert.equal(f?.afterMs, 245);
  assert.equal(f?.visibleMs, 50);
});

test("B: hubo que repetir la rotura, o el bloque quedó en pie", () => {
  const revert = [see(0, STONE, AIR, "PREDICTION"), start(0), see(245, AIR, STONE, "ACK")];
  assert.equal(findFlickers(revert)[0]?.kind, "B-rechazada");
  assert.equal(findFlickers(revert)[0]?.visibleMs, null);
  const retried = [...revert, see(300, STONE, AIR, "PREDICTION"), start(300, 2)];
  assert.equal(findFlickers(retried)[0]?.kind, "B-rechazada");
  const slow = [...revert, start(300, 2), see(600, STONE, AIR, "UPDATE")];
  assert.equal(findFlickers(slow)[0]?.kind, "B-rechazada");
});

test("C: el servidor puso otro bloque", () => {
  const f = findFlickers([see(0, STONE, AIR, "PREDICTION"), start(0), see(245, AIR, "minecraft:coal_ore", "ACK")]);
  assert.equal(f[0]?.kind, "C-otro-bloque");
});

test("no es parpadeo: rotura normal, colocación tardía o bloque nuevo", () => {
  assert.equal(findFlickers([see(0, STONE, AIR, "PREDICTION")]).length, 0);
  assert.equal(findFlickers([see(0, STONE, AIR, "PREDICTION"), see(9_000, AIR, STONE, "UPDATE")]).length, 0);
  assert.equal(findFlickers([see(0, AIR, STONE, "UPDATE")]).length, 0);
});

test("latencia: una confirmación cubre todas las secuencias anteriores", () => {
  assert.deepEqual(ackLatency([start(0, 1), start(50, 2), at(300, "ack", { seq: 2 })]), [300, 250]);
});

test("parseProbe ordena por tiempo e ignora una línea cortada", () => {
  const text = `${JSON.stringify(at(2, "b", {}))}\n${JSON.stringify(at(1, "a", {}))}\n{"type":"c`;
  assert.deepEqual(parseProbe(text).map((e) => e.type), ["a", "b"]);
});
