import assert from "node:assert/strict";
import { test } from "node:test";
import type { ClientTick, ServerEvent } from "../src/metrics.ts";
import type { AssignmentRow } from "../src/orchestrated.ts";
import { across, profile, render, windowSteps, type RunInput } from "../src/profile.ts";

/** `ms` desde el arranque; con `assignment` salvo que se pise. */
const tick = (ms: number, extra: Partial<ClientTick> = {}): ClientTick =>
  ({ tNanos: ms * 1e6, onGround: true, haste: 2, destroying: false, activity: "pica", sent: 1, assignment: 1, pos: [0, 0, 0], ...extra });
const idle = (ms: number, extra: Partial<ClientTick> = {}): ClientTick => {
  const { assignment: _, ...rest } = tick(ms, extra);
  return rest;
};
const run = (workers: Record<string, ClientTick[]>, extra: Partial<RunInput> = {}): RunInput =>
  ({ name: "r", workers: Object.entries(workers).map(([name, ticks]) => ({ name, ticks })), assignments: null, events: null, ...extra });
const near = (actual: number | null | undefined, expected: number) => assert.ok(Math.abs((actual ?? NaN) - expected) < 1e-9, `${actual} != ${expected}`);
const stateRow = (p: ReturnType<typeof profile>, state: string) => p.rows.find((r) => r.state === state)!;

test("cada tick dura lo que pasó desde el anterior", () => {
  const steps = windowSteps([idle(0), tick(50), tick(170), tick(200)]);
  assert.deepEqual(steps.map((s) => s.seconds), [0.05, 0.12, 0.03]);
});

test("la ventana va del primer al último tick con asignación", () => {
  const steps = windowSteps([idle(0), tick(50), idle(100), tick(150), idle(200)]);
  assert.deepEqual(steps.map((s) => s.tick.tNanos / 1e6), [50, 100, 150]);
  assert.deepEqual(windowSteps([idle(0), idle(50)]), []);
});

test("un salto de más de 1 s es un hueco y no se atribuye", () => {
  const p = profile([run({ W1: [idle(0), tick(500, { do: "mina-piedra" }), tick(2600, { do: "mina-piedra" }), tick(3000, { do: "mina-piedra" })] })]);
  near(stateRow(p, "mina-piedra").seconds.mean, 0.9);
  assert.equal(p.workers[0]!.gaps, 1);
  near(p.workers[0]!.gapSeconds, 2.1);
  // El hueco parte el tramo.
  assert.equal(p.longest.length, 2);
});

test("el promedio es entre workers, sin ponderar por tiempo", () => {
  const assignment = (worker: string, ix: number): AssignmentRow =>
    ({ id: ix, worker, layer: 0, ix, iz: 0, generation: 1, kind: "mine", from: 0, to: 1, end: "completed" });
  const p = profile([run({
    W1: [idle(0), tick(100, { do: "mina-piedra" }), tick(200, { do: "espera-sector" })],
    W2: [idle(0), tick(900, { do: "mina-piedra" })],
  }, {
    assignments: [assignment("W1", 0), assignment("W2", 1), assignment("W2", 2)],
    events: [50, 100, 150].map((ms): ServerEvent => ({ type: "break", pos: [0, 0, 0], player: "W1", tNanos: ms * 1e6 }))
      .concat({ type: "break", pos: [0, 0, 0], player: "W2", tNanos: 900e6 }),
  })]);
  const mine = stateRow(p, "mina-piedra");
  near(mine.seconds.mean, 0.5);
  assert.deepEqual([mine.seconds.min, mine.seconds.max], [0.1, 0.9]);
  near(mine.percent, 75);
  near(mine.percentNoWait, 100);
  near(mine.perSector, (0.1 + 0.45) / 2);
  // W1 rompió 2 dentro de su ventana (desde 100 ms) y W2 uno.
  near(mine.per1000, (50 + 900) / 2);
  assert.equal(stateRow(p, "espera-sector").percentNoWait, null);
  near(p.priorities.find((x) => x.state === "espera-sector")!.ceiling, (20 + 1 / 0.9) / 2);
  assert.equal(across([null, null]), null);
});

test("viaje aprovechable: walk sin mina-*, con la parte que tenía algo al alcance", () => {
  const p = profile([run({ W1: [
    idle(0),
    tick(100, { do: "mueve-carril", walk: true, reach: true, pos: [1, 0, 0] }),
    tick(200, { do: "mueve-carril", walk: true, reach: false, pos: [2, 0, 0] }),
    tick(300, { do: "mueve-carril", walk: true, pos: [3, 0, 0] }),
    tick(400, { do: "mina-piedra", walk: true, pos: [4, 0, 0] }),
    tick(500, { do: "mina-piedra", pos: [4, 0, 0] }),
    tick(600, { do: "objeto-espera", reach: true, pos: [4, 0, 0] }),
  ] })]);
  assert.deepEqual(p.travel.map((t) => t.state), ["mueve-carril"]);
  near(p.travel[0]!.seconds, 0.3);
  near(p.travel[0]!.reachPercent, 50);
  near(p.mining[0]!.walking, 0.1);
  near(p.mining[0]!.still, 0.1);
  near(p.distance.find((d) => d.state === "mueve-carril")!.blocks, 3);
  near(p.longest[0]!.seconds, 0.3);
  assert.deepEqual(p.longest[0]!.pos, [1, 0, 0]);
  near(p.longest[0]!.start, 0);
});

test("un `do` desconocido cuenta como otro y se avisa", () => {
  const p = profile([run({ W1: [tick(0, { do: "baila" }), tick(100, { do: "baila" })] })]);
  near(stateRow(p, "otro").seconds.mean, 0.1);
  assert.ok(p.warnings.some((w) => w.includes("`baila`")));
});

test("una corrida antigua usa activity en «sin detalle» y lo dice", () => {
  const p = profile([run({ W1: [idle(0), tick(100), tick(200, { activity: "regresa" })] })]);
  assert.deepEqual(p.rows.map((r) => [r.group, r.state]), [["sin detalle", null], ["sin detalle", "pica"], ["sin detalle", "regresa"]]);
  assert.equal(p.walkKnown, false);
  assert.deepEqual(p.priorities.map((x) => x.state), ["regresa"]);
  const text = render(p);
  assert.match(text, /corrida antigua/);
  assert.match(text, /No disponible/);
});
