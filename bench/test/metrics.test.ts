import assert from "node:assert/strict";
import { test } from "node:test";
import { aggregate, categorize, evaluate, type ClientTick, type RunData } from "../src/metrics.ts";

const TICK = 50e6;
const tick = (i: number, extra: Partial<ClientTick> = {}): ClientTick =>
  ({ tNanos: (i + 1) * TICK, onGround: true, haste: 2, destroying: false, activity: "apunta", sent: 3, ...extra });
const start = (tNanos: number, pos: number[], progressPerTick = 1.089) =>
  ({ type: "action", action: "START_DESTROY_BLOCK", seq: 1, tick: 0, tNanos, pos, progressPerTick });

/** Un segundo: rompe en los ticks pares y espera un traslado en los últimos cuatro. */
const base = (): RunData => {
  const pos = (i: number): [number, number, number] => [i, 0, 0];
  const broken = [0, 2, 4, 6, 8, 10, 12, 14];
  return {
    box: { min: { x: 0, y: 0, z: 0 }, max: { x: 19, y: 0, z: 0 } }, haste: true, complete: false, startNanos: 0, endNanos: 20 * TICK,
    ticks: Array.from({ length: 20 }, (_, i) => tick(i, i >= 16 ? { activity: "traslada" } : {})),
    probe: broken.map((i) => start(i * TICK + 1, pos(i))),
    server: broken.map((i) => ({ type: "break", pos: pos(i), cancelled: false })),
    plugin: { ticks: 60, seconds: 3, breaks: 8, msptP95: 2 }, missing: 8, collected: null, rtt: { expected: 245, measured: [246, 245] },
  };
};

test("calcula ritmo y reparto de ticks", () => {
  const m = evaluate(base());
  assert.deepEqual(m.motivos, []);
  assert.equal(m.bloquesPorSegundo, 8);
  assert.equal(m.bloquesPorSegundoActivo, 10);
  assert.equal(m.paquetesPorSegundo, 60);
  assert.equal(m.restos, null);
  assert.equal(evaluate({ ...base(), complete: true }).restos, 12);
  assert.deepEqual(m.ticks, { rompe: 40, apunta: 40, traslada: 20 });
});

test("cada rotura cae en el tick que la contiene", () => {
  const ticks = [tick(0), tick(1, { destroying: true }), tick(2, { onGround: false }), tick(3)];
  assert.deepEqual(categorize(ticks, [start(TICK, [0, 0, 0])]), ["rompe", "pica", "en el aire", "apunta"]);
});

test("una rotura fuera del volumen no cuenta como despejada", () => {
  const run = base();
  const m = evaluate({ ...run, server: [...run.server, { type: "break", pos: [0, 5, 0], cancelled: false }] });
  assert.equal(m.despejados, 8);
  assert.equal(m.fueraDelVolumen, 1);
  assert.equal(m.valida, true);
});

test("descarta las corridas que incumplen las condiciones", () => {
  const cases: [Partial<RunData>, RegExp][] = [
    [{ plugin: { ticks: 50, seconds: 3, breaks: 8, msptP95: 2 } }, /TPS/],
    [{ plugin: { ticks: 60, seconds: 3, breaks: 8, msptP95: 60 } }, /MSPT/],
    [{ ticks: base().ticks.slice(0, 19) }, /perdió ticks/],
    [{ rtt: { expected: 245, measured: [245, 260] } }, /RTT/],
    [{ missing: 9 }, /mundo 9/],
    [{ haste: false }, /Haste/],
    [{ ticks: base().ticks.map((t, i) => i > 8 ? { ...t, activity: "traslada" } : t) }, /traslados/],
  ];
  for (const [change, reason] of cases) {
    const m = evaluate({ ...base(), ...change });
    assert.equal(m.valida, false);
    assert.match(m.motivos.join(), reason);
  }
});

test("pide más repeticiones si el rango supera el 10 %", () => {
  assert.equal(aggregate("x", [10, 10.5, 10.9]).ampliar, false);
  assert.equal(aggregate("x", [10, 10.5, 11.2]).ampliar, true);
});
