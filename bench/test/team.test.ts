import assert from "node:assert/strict";
import { test } from "node:test";
import type { ClientTick, ServerEvent } from "../src/metrics.ts";
import { evaluateTeam, floors, gameCommand, mayStart, parseSlow, sectorsOf, strips, teamBox, type TeamData, type WorkerData } from "../src/team.ts";
import { volume } from "../src/terrain.ts";

test("las franjas son contiguas y cada una tiene dos sectores de 16 x 16", () => {
  const [a, b] = strips(2);
  assert.equal(a!.min.x, 448);
  assert.equal(b!.min.x, a!.max.x + 1);
  assert.equal(volume(teamBox(strips(8))), 20_480);
  assert.deepEqual(sectorsOf(b!).map((s) => [s.min.z, s.max.z, volume(s)]), [[0, 15, 1280], [16, 31, 1280]]);
});

test("el área crece hacia abajo y se parte en pisos de 5 con el resto al final", () => {
  const heights = (height: number) => floors(strips(1, height)[0]!).map((f) => [f.min.y, f.max.y]);
  assert.deepEqual(heights(5), [[58, 62]]);
  assert.deepEqual(heights(12), [[58, 62], [53, 57], [51, 52]]);
  assert.deepEqual(heights(7), [[58, 62], [56, 57]]);
  assert.equal(heights(147).length, 30);
  assert.equal(volume(strips(1, 12)[0]!), 6144);
});

test("nadie baja hasta que todos dan el piso anterior por limpio", () => {
  assert.equal(mayStart(2, [1, 0, 1]), false);
  assert.equal(mayStart(2, [1, 1, 1]), true);
  // También cuenta quien no es vecino.
  assert.equal(mayStart(3, [2, 2, 2, 1]), false);
  assert.equal(mayStart(3, [2, 2, 2, 2]), true);
});

test("--lento elige un worker y sus segundos", () => {
  assert.deepEqual(parseSlow("W3:30", 8), { worker: 2, seconds: 30 });
  assert.throws(() => parseSlow("W3:30", 2));
  assert.throws(() => parseSlow("3:30", 8));
});

test("romper por debajo antes de cerrar el piso invalida la corrida", () => {
  const under: ServerEvent = { type: "break", pos: [448, 57, 0], cancelled: false, player: "W1" };
  const box = (w: WorkerData) => ({ ...w, strip: { min: { ...w.strip.min, y: 56 }, max: w.strip.max } });
  const two = { ...data, workers: data.workers.map(box), server: [under, ...data.server], floors: [{ cerrado: 5, roturas: 1 }, { cerrado: 10, roturas: 6 }] };
  const early = evaluateTeam(two);
  assert.deepEqual(early.pisos.map((f) => [f.y, f.adelantadas]), [[[58, 62], 1], [[56, 57], 0]]);
  assert.ok(early.motivos.includes("1 roturas bajo el piso 1 antes de cerrarlo"));
  const late = evaluateTeam({ ...two, server: [...data.server, under] , floors: [{ cerrado: 5, roturas: 5 }, two.floors[1]!] });
  assert.equal(late.pisos[0]!.adelantadas, 0);
});

test("separa la espera del ritmo de trabajo", () => {
  const waited = ticks.map((t, i) => i >= 100 ? { ...t, activity: "espera" } : t);
  const w = evaluateTeam({ ...data, workers: [{ ...worker("W1"), ticks: waited }, worker("W2", second!)] }).workers[0]!;
  assert.deepEqual([w.segundosEspera, w.bloquesPorSegundo, w.bloquesPorSegundoSinEspera], [5, 0.2, 0.4]);
});

test("cada juego recibe su canal, su carpeta y su nombre", () => {
  const command = gameCommand(["java", "-Dbench.control=0", "Main", "--gameDir", "plantilla"], 4000, "carpeta", "W2");
  assert.deepEqual(command, ["java", "-Dbench.control=4000", "Main", "--gameDir", "carpeta", "--username", "W2"]);
  assert.throws(() => gameCommand(["java"], 1, "x", "W1"));
});

const ticks: ClientTick[] = Array.from({ length: 200 }, (_, i) => ({ tNanos: i * 5e7, onGround: true, haste: 2, destroying: false, activity: "avanza", sent: 2 }));
const [first, second] = strips(2);

const worker = (name: string, strip = first!): WorkerData => ({
  name, strip, ticks, startNanos: 0, endNanos: 1e10, complete: true, abandoned: 1,
  left: volume(strip) - 2, collected: { "minecraft:cobblestone": 2 }, freeSlots: 30, passes: [{ inicio: 0, fin: 9, piso: 10 }],
});
const broke = (player: string, x: number): ServerEvent => ({ type: "break", pos: [x, 60, 0], cancelled: false, player });

const data: TeamData = {
  floors: [{ cerrado: 10, roturas: 5 }],
  workers: [worker("W1"), worker("W2", second!)],
  server: [broke("W1", 448), broke("W1", 449), broke("W1", 449), broke("W2", 464), broke("W2", 465)],
  plugin: { ticks: 200, seconds: 10, breaks: 5, msptP95: 12, msptMax: 40, drops: { "minecraft:cobblestone": 6 },
    ground: { "minecraft:cobblestone": 1 }, despawned: {}, pickupAge: null, pickupTimer: null },
  rtt: { expected: 245, measured: [245, 246] },
  lowestFree: 4 * 2 ** 30,
};

test("resume cada worker y cuadra los objetos entre todos", () => {
  const m = evaluateTeam(data);
  assert.deepEqual(m.motivos, []);
  assert.deepEqual(m.workers.map((w) => [w.bloquesPorSegundo, w.roturas, w.fuera, w.paquetesPorSegundo, w.recogidos, w.abandonos]),
    [[0.2, 2, 0, 40, 2, 1], [0.2, 2, 0, 40, 2, 1]]);
  assert.equal(m.bloquesPorSegundoSumados, 0.4);
  assert.deepEqual(m.objetos["minecraft:cobblestone"], { soltados: 6, recogidos: 4, suelo: 1, desaparecidos: 0, perdidos: 1 });
  assert.equal(m.msptMax, 40);
});

test("romper fuera de la franja propia invalida la corrida", () => {
  const m = evaluateTeam({ ...data, server: [...data.server, broke("W1", 464), broke("W2", 600)] });
  assert.equal(m.workers[0]!.fuera, 1);
  assert.equal(m.fueraDelArea, 1);
  assert.equal(m.valida, false);
});
