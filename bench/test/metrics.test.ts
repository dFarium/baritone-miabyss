import assert from "node:assert/strict";
import { test } from "node:test";
import { aggregate, categorize, evaluate, parseClear, parseGameTime, parseTickP95, type ClientTick, type RunData } from "../src/metrics.ts";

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
  const m = evaluate({ ...run, server: [...run.server!, { type: "break", pos: [0, 5, 0], cancelled: false }] });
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

test("sin bench-probe los despejados salen del mundo", () => {
  const m = evaluate({ ...base(), server: null, missing: 10, outsideWorld: 3, plugin: { ticks: 60, seconds: 3, msptP95: 2 } });
  assert.deepEqual(m.motivos, []);
  assert.equal(m.despejados, 10);
  assert.equal(m.bloquesPorSegundo, 10);
  assert.equal(m.fueraDelVolumen, 3);
  assert.equal(m.repuestos, null);
  assert.equal(m.vetas.pctStone, null);
});

test("un dato del servidor sin medir queda null e invalida la corrida", () => {
  const m = evaluate({ ...base(), server: null, plugin: { ticks: null, seconds: 3, msptP95: null } });
  assert.equal(m.tps, null);
  assert.equal(m.msptP95, null);
  assert.equal(m.fueraDelVolumen, null);
  assert.match(m.motivos.join(), /TPS.*MSPT/);
});

test("contar más bloques que el mundo solo se admite si el servidor repone", () => {
  assert.equal(evaluate({ ...base(), missing: 6 }).valida, false);
  const m = evaluate({ ...base(), missing: 6, refills: true });
  assert.deepEqual(m.motivos, []);
  assert.equal(m.repuestos, 2);
  assert.equal(m.despejados, 6);
  assert.equal(m.bloquesPorSegundo, 6);
  assert.match(evaluate({ ...base(), missing: 9, refills: true }).motivos.join(), /mundo 9/);
});

test("vetas: avisos dentro de la ventana sobre las roturas de stone", () => {
  const run = base();
  const server = run.server!.map((e, i) => ({ ...e, state: i < 5 ? "minecraft:stone" : "minecraft:coal_ore" }));
  const find = (tNanos: number) => ({ type: "oreFind", tick: 0, tNanos });
  const m = evaluate({ ...run, server, probe: [...run.probe, find(TICK), find(21 * TICK)] });
  assert.deepEqual(m.vetas, { avisos: 1, pctStone: 20 });
});

test("lee las respuestas de time query y tick query", () => {
  assert.equal(parseGameTime("The game time is 12345 tick(s)"), 12345);
  assert.equal(parseGameTime("Unknown or incomplete command"), null);
  assert.equal(parseTickP95("Target tick rate: 20.0 per second.Average time per tick: 1.2ms (Target: 50.0ms)Percentiles: P50: 1.1ms P95: 2.3ms P99: 4.0ms, sample: 100"), 2.3);
  assert.equal(parseTickP95("Unknown or incomplete command"), null);
});

test("recogida por tipo: porcentaje sobre lo soltado y diferencias a la vista", () => {
  const items = {
    dropped: { "minecraft:cobblestone": 8, "minecraft:coal": 6, "minecraft:gravel": 6 },
    inventory: { "minecraft:cobblestone": 8, "minecraft:coal": 5, "minecraft:gravel": 2 },
    ground: { "minecraft:gravel": 4 },
  };
  const m = evaluate({ ...base(), items, freeSlots: 30 });
  assert.equal(m.valida, true);
  assert.equal(m.recogidoPct, 75);
  assert.deepEqual(m.objetos?.["minecraft:gravel"], { soltados: 6, recogidos: 2, suelo: 4 });
  assert.deepEqual(m.perdidos, { "minecraft:coal": 1 });
});

test("sin bench-probe la recogida sigue siendo cobblestone por bloque", () => {
  const m = evaluate({ ...base(), server: null, collected: 6 });
  assert.equal(m.recogidoPct, 75);
  assert.equal(m.objetos, null);
  assert.equal(m.perdidos, null);
});

test("un inventario sin huecos descarta la corrida", () => {
  assert.match(evaluate({ ...base(), freeSlots: 0 }).motivos.join(), /inventario/);
});

test("lo desaparecido no cuenta como perdido", () => {
  const items = {
    dropped: { "minecraft:cobblestone": 10 }, inventory: { "minecraft:cobblestone": 6 },
    ground: { "minecraft:cobblestone": 1 }, despawned: { "minecraft:cobblestone": 2 },
  };
  const age = { n: 3, median: 10, p95: 40, max: 4000, old: 1 };
  const m = evaluate({ ...base(), items, pickupAge: age });
  assert.deepEqual(m.desaparecidos, { "minecraft:cobblestone": 2 });
  assert.deepEqual(m.perdidos, { "minecraft:cobblestone": 1 });
  assert.equal(m.recogidoPct, 60);
  assert.deepEqual(m.edadRecogida, age);
});

test("lee la respuesta de clear", () => {
  assert.equal(parseClear("Removed 12 item(s) from player Player1"), 12);
  assert.equal(parseClear("No items were found on player Player1"), 0);
  assert.throws(() => parseClear("No entity was found"), /clear/);
});

test("pide más repeticiones si el rango supera el 10 %", () => {
  assert.equal(aggregate("x", [10, 10.5, 10.9]).ampliar, false);
  assert.equal(aggregate("x", [10, 10.5, 11.2]).ampliar, true);
});
