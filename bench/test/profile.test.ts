import assert from "node:assert/strict";
import { test } from "node:test";
import type { ClientTick, ServerEvent } from "../src/metrics.ts";
import { batchesOf, choicesOf, shortOrder, type Choice, type Point } from "../src/choices.ts";
import { tasksOf } from "../src/tasks.ts";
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

const choose = (of: Choice["of"], to: Point, ...others: Point[]): Choice => ({ of, to, n: others.length + 1, all: [to, ...others] });

test("parado con algo al alcance: estados sin walk, aparte del viaje", () => {
  const p = profile([run({ W1: [idle(0), tick(100, { do: "mina-busca", reach: true }), tick(200, { do: "mina-busca", reach: false })] })]);
  assert.deepEqual(p.travel, []);
  near(p.standing[0]!.seconds, 0.2);
  near(p.standing[0]!.reachPercent, 50);
});

test("elección: bloques de más, y caminado frente a recta hasta llegar", () => {
  // Desde el centro de un bloque: elige el de 10 habiendo uno a 2, y rodea para llegar.
  const at = (x: number, z: number): Point => [x + 0.5, 0.5, z + 0.5];
  const steps = windowSteps([
    tick(0, { pos: at(0, 0), choice: choose("objeto", [10.5, 0.5, 0.5], [2.5, 0.5, 0.5]) }),
    tick(100, { pos: at(0, 4) }),
    tick(200, { pos: at(10, 4) }),
    tick(300, { pos: at(10, 0) }),
    tick(400, { pos: at(10, 3) }),
  ]).map((s, i, all) => ({ ...s, moved: i ? Math.hypot(s.tick.pos![0] - all[i - 1]!.tick.pos![0], s.tick.pos![2] - all[i - 1]!.tick.pos![2]) : 0 }));
  const [made] = choicesOf("r", "W1", 0, steps);
  near(made!.extra, 8);
  assert.deepEqual(made!.nearest, [2.5, 0.5, 0.5]);
  near(made!.walked, 18);
  near(made!.straight, 10);
  assert.ok(made!.arrived);
});

test("elección sin llegar: corta en la siguiente del mismo tipo, y el empate no cuenta", () => {
  const p = profile([run({ W1: [
    tick(0, { pos: [0.5, 0.5, 0.5], choice: choose("pared", [20, 0, 0], [-20, 0, 0]) }),
    tick(100, { pos: [3.5, 0.5, 0.5], choice: choose("objeto", [3, 0, 0]) }),
    tick(200, { pos: [5.5, 0.5, 0.5], choice: choose("pared", [20, 0, 0]) }),
    tick(300, { pos: [7.5, 0.5, 0.5] }),
  ] })]);
  const wall = p.elections.types.find((t) => t.of === "pared")!;
  assert.equal(wall.count, 2);
  near(wall.notNearestPercent, 0);
  assert.equal(wall.extraMean, null);
  near(wall.walkedMean, (5 + 2) / 2);
  assert.equal(wall.arrived, 0);
});

test("orden de la tanda: frente al corto desde el mismo inicio, separando asignaciones y sin cofres", () => {
  const start: Point = [0.5, 0.5, 0.5];
  const pick = (ms: number, x: number, assignment = 1, of: Choice["of"] = "parche") =>
    tick(ms, { pos: start, assignment, choice: choose(of, [x, 0, 0]) });
  const made = choicesOf("r", "W1", 0, windowSteps([pick(0, 10), pick(1, 2), pick(2, 6), pick(3, 4, 2), pick(4, 1, 2, "cofre"), pick(5, 9, 2, "cofre")]));
  const batches = batchesOf(made);
  assert.equal(batches.length, 1);
  assert.equal(batches[0]!.points, 3);
  near(batches[0]!.real, 10 + 8 + 4);
  near(batches[0]!.short, 10);
});

test("2-opt acorta lo que deja el vecino más próximo", () => {
  // Desde 0: el más próximo va a 1, -1.5 y 4 (9 bloques); empezando por -1.5 son 7.
  const order = shortOrder([0, 0, 0], [[1, 0, 0], [-1.5, 0, 0], [4, 0, 0]]);
  assert.deepEqual(order.map((p) => p[0]), [-1.5, 1, 4]);
});

test("el informe trae las elecciones y las peores", () => {
  const p = profile([run({ W1: [idle(0), tick(100, { do: "pared-camino", choice: choose("pared", [9, 0, 0], [1, 0, 0]) })] })]);
  assert.equal(p.elections.worst[0]!.worker, "W1");
  assert.match(render(p), /## 7\. Elecciones[\s\S]*9 0 0 \| 1 0 0/);
});

const event = (type: string, ms: number, extra: Partial<ServerEvent> = {}): ServerEvent =>
  ({ type, pos: [0, 0, 0], player: "W1", tNanos: ms * 1e6, ...extra });
const rates = () => ({ stoneSeconds: 0, stoneBlocks: 0, oreSeconds: 0, oreBlocks: 0 });
/** Un tick cada 500 ms, uno por estado. */
const timeline = (...states: (string | [string, Partial<ClientTick>])[]) => windowSteps([idle(0),
  ...states.map((s, i) => (typeof s === "string" ? tick(500 * (i + 1), { do: s }) : tick(500 * (i + 1), { do: s[0], ...s[1] })))]);

test("pared: del primer al último pared-* del sector, con minerales y huecos como unidades", () => {
  const steps = timeline("mina-piedra", ["pared-camino", { walk: true }], "pared-mina", "mina-busca", "pared-parcha", "mina-piedra");
  const all = tasksOf("r", "W1", 0, steps, [
    event("break", 400, { state: "minecraft:stone" }),
    event("break", 1400, { state: "minecraft:coal_ore" }),
    event("place", 2400, { state: "minecraft:stone" }),
    event("break", 2900, { state: "minecraft:stone" }),
  ], rates());
  const wall = all.find((t) => t.kind === "pared")!;
  near(wall.seconds, 2);
  assert.equal(wall.units, 2);
  near(wall.walking, 0.5);
  near(wall.acting, 1);
  near(wall.idle, 0.5);
  assert.deepEqual(all.filter((t) => t.kind === "excavar").map((t) => t.units), [1, 1]);
});

test("depósito: de mueve-deposito al fin de mueve-vuelta, con los montones de las notas", () => {
  const steps = timeline("mina-piedra", "mueve-deposito", ["depo-cofre", { deposit: { stacks: 3 } }], "mueve-cofres",
    ["depo-mochila", { deposit: { packed: 2 } }], "mueve-vuelta", "mueve-vuelta", "mina-piedra", ["depo-mochila", { deposit: { packed: 1 } }]);
  const all = tasksOf("r", "W1", 0, steps, [], rates());
  assert.deepEqual(all.map((t) => [t.kind, t.units]), [["excavar", 0], ["depósito", 5], ["excavar", 0], ["mochila", 1]]);
  near(all[1]!.seconds, 3);
});

test("se unen los tramos separados por menos de 1 s, y lo que no sacó nada va aparte", () => {
  const ticks = [idle(0), tick(500, { do: "objeto-camino" }), tick(900, { do: "mina-piedra" }), tick(1400, { do: "objeto-espera" }),
    tick(1900, { do: "mina-piedra" }), tick(2400, { do: "mina-piedra" }), tick(2900, { do: "objeto-camino" })];
  const p = profile([run({ W1: ticks }, { events: [event("pickup", 1300, { amount: 4 }), event("break", 2300, { state: "minecraft:stone" })] })]);
  const objects = p.tasks.summary.find((s) => s.kind === "objetos")!;
  assert.equal(objects.count, 2);
  assert.equal(objects.units, 4);
  near(objects.perUnit, 1.4 / 4);
  assert.deepEqual([objects.wasted!.count, objects.wasted!.seconds], [1, 0.5]);
  // Un bloque de piedra en 1 s de mina-piedra.
  near(p.tasks.secondsPerStone, 1.4);
  near(objects.stonePerUnit, 0.35 / 1.4);
  assert.match(render(p), /## Tareas: cuánto cuesta cada una/);
});
