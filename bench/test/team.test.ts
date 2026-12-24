import assert from "node:assert/strict";
import { test } from "node:test";
import type { ClientTick, ServerEvent } from "../src/metrics.ts";
import { evaluateTeam, gameCommand, mayStart, sectorsOf, strips, teamBox, type TeamData, type WorkerData } from "../src/team.ts";
import { volume } from "../src/terrain.ts";

test("las franjas son contiguas y cada una tiene dos sectores de 16 x 16", () => {
  const [a, b] = strips(2);
  assert.equal(a!.min.x, 448);
  assert.equal(b!.min.x, a!.max.x + 1);
  assert.equal(volume(teamBox(strips(8))), 20_480);
  assert.deepEqual(sectorsOf(b!).map((s) => [s.min.z, s.max.z, volume(s)]), [[0, 15, 1280], [16, 31, 1280]]);
});

test("con varias pasadas el área crece hacia abajo", () => {
  const [a] = strips(1, 3);
  assert.deepEqual([a!.min.y, a!.max.y, volume(a!)], [48, 62, 7680]);
  assert.equal(strips(1)[0]!.min.y, 58);
});

test("nadie empieza una pasada si un vecino inmediato va dos por detrás", () => {
  assert.equal(mayStart(2, [1, 0, 0], 0), true);
  assert.equal(mayStart(3, [2, 0, 2], 0), false);
  assert.equal(mayStart(3, [2, 1, 0], 0), true);
  // El de en medio espera a los dos lados; los que no son vecinos no cuentan.
  assert.equal(mayStart(3, [1, 2, 0], 1), false);
  assert.equal(mayStart(3, [1, 2, 1, 0], 1), true);
  assert.equal(mayStart(4, [3], 0), true);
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
  left: volume(strip) - 2, collected: { "minecraft:cobblestone": 2 }, freeSlots: 30, passes: [{ inicio: 0, fin: 10 }],
});
const broke = (player: string, x: number): ServerEvent => ({ type: "break", pos: [x, 60, 0], cancelled: false, player });

const data: TeamData = {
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
