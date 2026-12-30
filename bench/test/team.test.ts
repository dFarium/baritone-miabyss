import assert from "node:assert/strict";
import { test } from "node:test";
import type { ClientTick, ServerEvent } from "../src/metrics.ts";
import { completeness, evaluateInterruption, evaluateTeam, floors, gameCommand, mayStart, parsePosition, parseSlow, sectorsOf, strips, teamBox, type TeamData, type WorkerData, watcherCommand } from "../src/team.ts";
import { volume } from "../src/terrain.ts";

/** Un tick por cada [estado, x], con la orden y la actividad que se indiquen. */
const path = (...steps: [string, number, Partial<ClientTick>?][]): ClientTick[] => steps.map(([state, x, extra], i) => ({
  tNanos: (i + 1) * 5e7, onGround: true, haste: 2, destroying: false, activity: "pica", sent: 1, state, pos: [x, 58, 0], ...extra,
}));
const base = { startNanos: 0, server: [] as ServerEvent[] };

test("una pausa válida suelta, no se mueve y retoma donde estaba", () => {
  const ticks = path(["MINING", 1], ["MINING", 1.2, { order: "pausar" }], ["PAUSED", 1.4], ["PAUSED", 1.5], ["PAUSED", 1.5], ["MINING", 1.6]);
  const ok = evaluateInterruption({ ...base, tipo: "pausa", ticks, pause: { confirmedNanos: 2e8, breaks: 0 } });
  assert.deepEqual(ok.motivos, []);
  assert.deepEqual(ok.prueba, { tipo: "pausa", pedida: 0.1, tardoEnSoltarse: 0.05, duracion: 0.15, distanciaAlRetomar: 0.4, traslados: [] });
  const moved = evaluateInterruption({ ...base, tipo: "pausa", ticks: ticks.map((t, i) => i === 4 ? { ...t, pos: [2, 58, 0] } : t), pause: { confirmedNanos: 2e8, breaks: 3 } });
  assert.deepEqual(moved.motivos, ["se movió 0.5 bloques en pausa", "rompió 3 bloques en pausa"]);
});

test("la visita exige llegar y volver al punto de trabajo; el corte, seguir desde el último tick", () => {
  const visit = path(["MINING", 10], ["NAVIGATING", 9, { order: "visita", activity: "visita" }], ["WAITING", 1, { activity: "visita" }], ["NAVIGATING", 8], ["MINING", 8.5]);
  const gone = evaluateInterruption({ ...base, tipo: "visita", ticks: visit, target: [1, 0] });
  assert.deepEqual(gone.motivos, ["retomó a 1.5 bloques del punto de trabajo"]);
  assert.deepEqual(gone.prueba.traslados, [{ segundos: 0.05, bloques: 1, paquetesPorSegundo: 20 }, { segundos: 0.05, bloques: 7, paquetesPorSegundo: 20 }]);
  assert.deepEqual(evaluateInterruption({ ...base, tipo: "visita", ticks: visit.slice(0, 2), target: [1, 0] }).motivos,
    ["la interrupción no llegó a soltar y retomar la excavación", "no llegó al destino de la visita"]);
  const cut = evaluateInterruption({ ...base, tipo: "corte", ticks: path(["MINING", 3], ["MINING", 4], ["NAVIGATING", 4.2], ["MINING", 4.3]), cutAt: 2 });
  assert.deepEqual(cut.motivos, []);
  assert.equal(cut.prueba.distanciaAlRetomar, 0.3);
  assert.equal(cut.prueba.duracion, 0.1);
});

test("cortado a media ida, debe volver andando al punto guardado, lejos del corte", () => {
  // El juego muere en x = 15, a 5 del punto de trabajo; el nuevo arranca ya caminando.
  const ticks = path(["MINING", 20], ["NAVIGATING", 19, { order: "visita", activity: "visita" }], ["NAVIGATING", 14, { activity: "visita" }],
    ["NAVIGATING", 16, { activity: "regresa" }], ["MINING", 19.8]);
  const run = evaluateInterruption({ ...base, tipo: "visita-corte", ticks, cutAt: 3, saved: [20, 0], target: [1, 0] });
  assert.deepEqual(run.motivos, []);
  assert.equal(run.prueba.distanciaAlRetomar, 0.2);
  assert.deepEqual(run.prueba.traslados.map((t) => t.bloques), [6, 0]);
  assert.deepEqual(evaluateInterruption({ ...base, tipo: "visita-corte", ticks, cutAt: 3, saved: [14, 0] }).motivos,
    ["retomó a 5.8 bloques del punto de trabajo", "el punto guardado no era el de trabajo", "el punto guardado era el lugar del corte"]);
});

test("la pausa de una visita tiene que caer en plena ida", () => {
  const ticks = path(["MINING", 10], ["NAVIGATING", 9, { order: "visita", activity: "visita" }], ["NAVIGATING", 8, { activity: "visita" }],
    ["PAUSED", 8, { order: "pausar" }], ["PAUSED", 8], ["NAVIGATING", 1, { activity: "visita" }], ["MINING", 9.8]);
  const data = { ...base, tipo: "visita-pausa" as const, target: [1, 0] as const, pause: { confirmedNanos: 2e8, breaks: 0 } };
  assert.deepEqual(evaluateInterruption({ ...data, ticks }).motivos, []);
  assert.deepEqual(evaluateInterruption({ ...data, ticks: ticks.map((t, i) => i === 2 ? { ...t, state: "WAITING" } : t) }).motivos, ["la pausa no cayó en un traslado"]);
});

test("la rampa exige llegar a la altura del cofre; el corte de un depósito, caer en el traspaso y terminarlo", () => {
  const up = (y: number) => path(["MINING", 10], ["NAVIGATING", 9, { order: "visita", activity: "visita" }],
    ["WAITING", 1, { activity: "visita", pos: [1, y, 0] }], ["MINING", 9.8]);
  assert.deepEqual(evaluateInterruption({ ...base, tipo: "rampa", ticks: up(63), target: [1, 0, 63] }).motivos, []);
  assert.deepEqual(evaluateInterruption({ ...base, tipo: "rampa", ticks: up(58), target: [1, 0, 63] }).motivos, ["no llegó al destino de la visita"]);

  const ticks = path(["MINING", 10], ["DEPOSITING", 1], ["NAVIGATING", 1], ["DEPOSITING", 1], ["NAVIGATING", 5], ["MINING", 9.8]);
  const data = { ...base, tipo: "deposito-corte" as const, cutAt: 2, saved: [10, 0] as const };
  assert.deepEqual(evaluateInterruption({ ...data, ticks }).motivos, []);
  assert.deepEqual(evaluateInterruption({ ...data, ticks: ticks.map((t, i) => i === 1 || i === 3 ? { ...t, state: "NAVIGATING" } : t) }).motivos,
    ["el corte no cayó en un traspaso", "no terminó de depositar al volver"]);
});

test("la posición del servidor se lee de `data get`", () => {
  assert.deepEqual(parsePosition("W1 has the following entity data: [457.25d, 58.0d, -0.5d]"), [457.25, 58, -0.5]);
  assert.throws(() => parsePosition("No entity was found"));
});

test("un traslado no puede romper ni colocar, salvo lo que ya iba en camino al salir", () => {
  const ticks = path(["MINING", 1], ...Array.from({ length: 20 }, (): [string, number] => ["NAVIGATING", 2]));
  const at = (type: string, tNanos: number): ServerEvent => ({ type, pos: [0, 0, 0], tNanos });
  const run = (server: ServerEvent[]) => evaluateInterruption({ ...base, tipo: "ninguna", ticks, server }).motivos;
  assert.deepEqual(run([at("break", 3e8)]), []);
  assert.deepEqual(run([at("break", 9e8), at("place", 2e9)]), ["1 roturas durante un traslado", "1 bloques colocados"]);
});

test("una prueba con restos u objetos sin recoger no vale", () => {
  const m = evaluateTeam(data);
  assert.deepEqual(completeness({ ...m, restos: 0, fueraDelArea: 0, objetos: {} }), []);
  assert.deepEqual(completeness({ ...m, restos: 2, fueraDelArea: 0, objetos: { "minecraft:coal": { soltados: 3, recogidos: 2, suelo: 1, desaparecidos: 0, perdidos: 0 } } }),
    ["quedan 2 bloques sin picar", "minecraft:coal: recogidos 2 de 3"]);
});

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

test("el espectador entra directo al servidor y sin runner", () => {
  const template = ["java", "-Dbench.control=4000", "Main", "--quickPlayMultiplayer", "127.0.0.1:1", "--width", "640", "--height", "360", "--gameDir", "plantilla"];
  assert.deepEqual(watcherCommand(template, 25666, "carpeta", "Mirador"), ["java", "-Dbench.control=0", "Main",
    "--quickPlayMultiplayer", "127.0.0.1:25666", "--width", "1280", "--height", "720", "--gameDir", "carpeta", "--username", "Mirador"]);
  assert.throws(() => watcherCommand(["java", "-Dbench.control=0", "--gameDir", "x"], 1, "x", "Mirador"));
});
