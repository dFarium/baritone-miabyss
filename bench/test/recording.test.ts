import assert from "node:assert/strict";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { gzipSync } from "node:zlib";
import { checkRecording, decisionProblem, type Report } from "../src/check-recording.ts";
import { compress, exportDispatch, zoneCommands } from "../src/recording-files.ts";
import { readLines, replay, stateAt, World } from "../src/recording.ts";

type Lines = Record<string, unknown>[];
const jsonl = (lines: Lines) => lines.map((l) => JSON.stringify(l)).join("\n") + "\n";

const region = (t: number, extra: object, pal: string[], rle: [number, number][]) =>
  ({ k: "region", t, ...extra, min: [0, 0, 0], max: [2, 0, 0], pal, rle });
const stone = "minecraft:stone", air = "minecraft:air";
const cobble = { casilla: 0, objeto: "minecraft:cobblestone", n: 5 };

/** Una corrida mínima que pasa las seis: un worker rompe una piedra y recoge lo que suelta. */
const server = (): Lines => [
  { k: "cab", t: 0, v: 1 },
  region(0, { fase: "inicio" }, [stone], [[0, 3]]),
  { k: "cont", t: 0, p: [1, 0, 0], tipo: "minecraft:chest", fase: "inicio", items: [] },
  { k: "tick", t: 0, ms: 1000, gt: 100, j: { W1: { pos: [0.5, 1, 0.5], vida: 20 } } },
  { k: "b", t: 1, p: [0, 0, 0], de: stone, a: air, por: "rotura" },
  { k: "o+", t: 1, id: 7, objeto: "minecraft:cobblestone", n: 1, pos: [0.5, 0.5, 0.5] },
  { k: "tick", t: 1, ms: 1050, gt: 101 },
  { k: "o-", t: 2, id: 7, fin: "recogido", jug: "W1" },
  { k: "cont", t: 2, p: [1, 0, 0], items: [cobble] },
  { k: "tick", t: 2, ms: 1100, gt: 102, j: { W1: { pos: [1.5, 1, 0.5] } } },
  region(2, { fase: "fin" }, [air, stone], [[0, 1], [1, 2]]),
  { k: "cont", t: 2, p: [1, 0, 0], fase: "fin", items: [cobble] },
  { k: "inv", t: 2, jug: "W1", fase: "fin", items: [{ casilla: 0, objeto: "minecraft:cobblestone", n: 1 }] },
];

const worker = (): Lines => [
  { k: "cab", t: 0, v: 1, worker: "W1" },
  region(1, { por: "zona" }, [stone], [[0, 3]]),
  { k: "t", t: 1, ms: 1057, gt: 101, pos: [0.5, 1, 0.5], vida: 20 },
  { k: "d", t: 2, id: 1, of: "bloque", cand: [{ s: [2], x: "lejos" }, { s: [3, 1] }, { s: [3, 2] }], a: 1 },
  { k: "a", t: 2, accion: "start_destroy_block", p: [0, 0, 0], seq: 4 },
  { k: "b", t: 2, p: [0, 0, 0], de: stone, a: air, por: "prediccion" },
  { k: "ack", t: 2, seq: 4 },
  { k: "df", t: 2, id: 1, fin: "hecho" },
  { k: "inv", t: 2, casilla: 0, objeto: "minecraft:cobblestone", n: 1 },
  { k: "t", t: 2, ms: 1107, gt: 102, pos: [1.5, 1, 0.5], vida: null },
];

const dispatch = (): Lines => [
  { k: "cab", t: 0, v: 1 },
  { k: "reparto", t: 0, ms: 1000, decisiones: [{ worker: 1, cand: [{ s: [0, 0, 0] }, { s: [1, 0, 1] }], a: 0 }] },
];

async function check(files: Record<string, Lines>): Promise<Report> {
  const dir = await mkdtemp(join(tmpdir(), "grabacion-"));
  try {
    for (const [name, lines] of Object.entries(files)) {
      await writeFile(join(dir, name), name.endsWith(".gz") ? gzipSync(jsonl(lines)) : jsonl(lines));
    }
    return await checkRecording(dir);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
}

const run = (change: (files: { server: Lines; worker: Lines; dispatch: Lines }) => void = () => undefined): Promise<Report> => {
  const files = { server: server(), worker: worker(), dispatch: dispatch() };
  change(files);
  return check({ "grabacion-servidor.jsonl.gz": files.server, "grabacion-W1.jsonl": files.worker, "reparto.jsonl.gz": files.dispatch,
    "client-ticks-W1.jsonl": [] });
};
const failing = (report: Report) => report.checks.filter((c) => c.problems > 0).map((c) => c.name);
const without = (lines: Lines, k: string) => lines.splice(lines.findIndex((l) => l.k === k), 1);

test("una grabación coherente pasa las seis comprobaciones y da el desfase de relojes", async () => {
  const report = await run();
  assert.deepEqual(failing(report), []);
  assert.ok(report.ok);
  assert.deepEqual(report.clockOffsetMs, { W1: 7 });
});

test("1: un cambio de bloque sin anotar", async () => {
  assert.ok(failing(await run(({ server: s }) => without(s, "b"))).includes("Mundo"));
});

test("2: el worker ve un bloque que el servidor nunca tuvo, o no ve un cambio en su zona", async () => {
  const wrong = await run(({ worker: w }) => w.push({ k: "b", t: 2, p: [2, 0, 0], de: stone, a: "minecraft:dirt", por: "servidor" }));
  assert.deepEqual(failing(wrong), ["Vista del worker"]);
  // Con `zonas`, quedarse con el valor anterior dentro de la zona también es un fallo.
  const blind = (watching: number[][]) => run(({ server: s, worker: w }) => {
    w.splice(w.findIndex((l) => l.k === "b"), 1);
    w.splice(1, 0, { k: "zonas", t: 1, grupo: "sector", cajas: watching });
    s.push({ k: "tick", t: 3, ms: 1150, gt: 103 });
    for (let t = 3; t < 50; t++) w.push({ k: "t", t, ms: 1100 + t * 50, gt: 100 + t });
  });
  assert.deepEqual(failing(await blind([[0, 0, 0, 2, 0, 0]])), ["Vista del worker"]);
  assert.deepEqual(failing(await blind([[1, 0, 0, 2, 0, 0]])), []);
});

test("3: inventario y cofre que no salen de sus cambios", async () => {
  assert.deepEqual(failing(await run(({ worker: w }) => without(w, "inv"))), ["Inventarios y cofres"]);
  const chest = await run(({ server: s }) => s.splice(s.findIndex((l) => l.k === "cont" && l.t === 2 && !l.fase), 1));
  assert.deepEqual(failing(chest), ["Inventarios y cofres"]);
});

test("4: tick perdido, acción sin confirmar y líneas descartadas", async () => {
  const gap = await run(({ worker: w }) => w.push({ k: "t", t: 5, ms: 1300, gt: 105 }));
  assert.match(gap.checks[3]!.examples[0]!, /faltan los ticks 3 a 4/);
  const silent = await run(({ worker: w }) => {
    without(w, "ack");
    for (let t = 3; t < 60; t++) w.push({ k: "t", t, ms: 1100 + t * 50, gt: 100 + t });
  });
  assert.deepEqual(failing(silent), ["Continuidad"]);
  assert.deepEqual(failing(await run(({ server: s }) => s.push({ k: "perdidos", t: 2, n: 3 }))), ["Continuidad"]);
});

test("5: decisión sin desenlace, o que no eligió el de menor puntaje, también en el reparto", async () => {
  assert.deepEqual(failing(await run(({ worker: w }) => without(w, "df"))), ["Decisiones"]);
  assert.deepEqual(failing(await run(({ worker: w }) => { (w.find((l) => l.k === "d") as { a: number }).a = 2; })), ["Decisiones"]);
  const late = await run(({ dispatch: d }) => {
    (d[1] as { decisiones: { a: number }[] }).decisiones[0]!.a = 1;
  });
  assert.match(late.checks[4]!.examples[0]!, /reparto 0, worker 1/);
  assert.equal(decisionProblem({ cand: [{ s: [1] }], a: null, motivo: "nada a la vista" }), null);
  assert.match(decisionProblem({ cand: [], a: null })!, /no dice por qué/);
  assert.match(decisionProblem({ cand: [{ x: "lejos" }], a: 0 })!, /descartado/);
});

test("6: un objeto del que no se sabe qué fue", async () => {
  assert.deepEqual(failing(await run(({ server: s }) => without(s, "o-"))), ["Objetos"]);
  const ground = await run(({ server: s }) => s.splice(s.findIndex((l) => l.k === "o-"), 1, { k: "o", t: 2, id: 7, fin: "en-el-suelo" }));
  assert.deepEqual(failing(ground), []);
});

test("sin los archivos lo dice", async () => {
  const report = await check({ "client-ticks-W1.jsonl": [] });
  assert.ok(!report.ok);
  assert.match(report.checks[3]!.examples[0]!, /falta grabacion-W1/);
});

test("el lector reconstruye lo omitido, el mundo y el inventario en cualquier tick", async () => {
  const dir = await mkdtemp(join(tmpdir(), "grabacion-"));
  try {
    const path = join(dir, "grabacion-W1.jsonl.gz");
    // La última línea, cortada.
    await writeFile(path, gzipSync(jsonl(worker()) + '{"k":"t","t":3,'));
    const early = await stateAt(path, 1);
    assert.equal(early.world.get([0, 0, 0]), stone);
    assert.equal(early.self.vida, 20);
    const ticks: number[] = [];
    let last;
    for await (const state of replay(path)) {
      ticks.push(state.t);
      last = state;
    }
    assert.deepEqual(ticks, [0, 1, 2]);
    assert.equal(last!.world.get([0, 0, 0]), air);
    assert.deepEqual(last!.self.pos, [1.5, 1, 0.5]);
    assert.ok(!("vida" in last!.self));
    assert.equal(last!.inventories.get("")!.get(0)!.n, 1);

    const merged = await stateAt(path, 99);
    assert.equal(merged.self.gt, 102);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});

test("el mundo ordena las propiedades del bloque y manda la región más nueva", () => {
  const world = new World();
  world.region({ min: [0, 0, 0], max: [1, 0, 1], pal: ["a:door[open=true,half=lower]", "?"], rle: [[0, 3], [1, 1]] });
  assert.equal(world.get([0, 0, 0]), "a:door[half=lower,open=true]");
  assert.equal(world.get([1, 0, 1]), undefined);
  world.region({ min: [1, 0, 0], max: [1, 0, 0], pal: ["a:air"], rle: [[0, 1]] });
  assert.equal(world.get([1, 0, 0]), "a:air");
  assert.equal([...world.blocks()].length, 3);
});

test("las zonas llevan su margen y el reparto se exporta por páginas y comprimido", async () => {
  const box = (x: number, y: number, z: number) => ({ min: { x: 0, y: 0, z: 0 }, max: { x, y, z } });
  assert.deepEqual(zoneCommands(box(31, 4, 15), [], null), ["bench zona -16 -16 -16 47 20 31"]);
  assert.equal(zoneCommands(box(31, 4, 15), [box(3, 3, 3)], box(5, 5, 5))[1], "bench zona -2 -2 -2 5 5 5");

  const dir = await mkdtemp(join(tmpdir(), "grabacion-"));
  try {
    const rows = Array.from({ length: 450 }, (_, i) => `${i + 1}\t{"k": "reparto", "t": ${i}}`);
    const query = async (sql: string) => rows.filter((r) => Number(r.split("\t")[0]) > Number(/id > (\d+)/.exec(sql)![1])).slice(0, 200).join("\n");
    assert.equal(await exportDispatch(query, 3, join(dir, "reparto.jsonl.gz")), 450);
    const times: number[] = [];
    for await (const line of readLines(join(dir, "reparto.jsonl.gz"))) times.push(line.t);
    assert.equal(times.length, 451);
    assert.equal(times.at(-1), 449);
    await writeFile(join(dir, "a.jsonl"), "{}\n");
    assert.equal(await compress(join(dir, "a.jsonl"), join(dir, "a.jsonl.gz")), true);
    assert.equal(await compress(join(dir, "a.jsonl"), join(dir, "b.gz")), false);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});
