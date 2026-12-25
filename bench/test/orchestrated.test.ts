import assert from "node:assert/strict";
import { test } from "node:test";
import type { ServerEvent } from "../src/metrics.ts";
import { evaluateOrchestrated, joinSummaries, orchestratedTerrain, parseSectors, type AssignmentRow, type OrchestratedData, type SectorRow } from "../src/orchestrated.ts";
import { arena, sunken, surroundings } from "../src/terrain.ts";

/** Dos pisos de un sector: caja x 448..463, y 36..42, z 0..15. */
const { box } = orchestratedTerrain(1, 1, 7);
const row = (id: number, layer: number, kind: "mine" | "verify", from: number, to: number, extra: Partial<AssignmentRow> = {}): AssignmentRow =>
  ({ id, worker: "W1", layer, ix: 0, iz: 0, generation: id, kind, from, to, end: "completed", ...extra });
const broke = (ms: number, y: number, player = "W1", x = 450): ServerEvent => ({ type: "break", pos: [x, y, 3], player, ms, cancelled: false });
const sectors: SectorRow[] = [0, 1].map((layer) => ({ layer, ix: 0, iz: 0, status: "verified", reworkCount: 0 }));
const good: OrchestratedData = {
  box, test: "ninguna", cutWorker: null, interrupted: false, projectStatus: "completed", sectors,
  assignments: [row(1, 0, "mine", 1_000, 5_000), row(2, 0, "verify", 5_000, 6_000), row(3, 1, "mine", 6_000, 9_000), row(4, 1, "verify", 9_000, 9_500)],
  server: [broke(2_000, 42), broke(5_300, 38), broke(7_000, 37)],
  drops: { "minecraft:cobblestone": 3 }, collected: { "minecraft:cobblestone": 3 }, ground: {}, despawned: {}, left: 0,
  workers: [{ name: "W1", ticks: [{ tNanos: 0, onGround: true, haste: 2, destroying: false, activity: "", sent: 2, state: "WAITING" }] }],
};

test("la caja se alinea con los sectores de 16 y el alto se reparte hacia abajo", () => {
  assert.deepEqual(orchestratedTerrain(2, 1, 7).box, { min: { x: 448, y: 36, z: 0 }, max: { x: 479, y: 42, z: 15 } });
  assert.deepEqual(parseSectors("2x2"), { columns: 2, rows: 2 });
  assert.throws(() => parseSectors("2"));
});

test("una corrida limpia es válida; la rotura que llega tarde entra en la tolerancia", () => {
  const result = evaluateOrchestrated(good);
  assert.deepEqual(result.motivos, []);
  assert.equal(result.repasos, 2);
  assert.deepEqual(result.workers, [{ nombre: "W1", roturas: 3, paquetesPorSegundo: 40, segundosEsperando: 0.05 }]);
});

test("rotura sin asignación: de otro worker, en un repaso, fuera de plazo o fuera del área", () => {
  const result = evaluateOrchestrated({ ...good, server: [broke(2_000, 42, "W2"), broke(5_600, 42), broke(800, 42), broke(2_000, 42, "W1", 440)] });
  assert.equal(result.sinAsignacion, 3);
  assert.equal(result.fueraDelArea, 1);
});

test("piso adelantado: romper o recibir el de abajo antes de cerrar el de arriba", () => {
  const result = evaluateOrchestrated({
    ...good, assignments: [...good.assignments.slice(0, 2), row(3, 1, "mine", 5_500, 9_000), good.assignments[3]!], server: [broke(5_700, 37)],
  });
  assert.equal(result.pisoAdelantado, 1);
  assert.ok(result.motivos.some((m) => m.includes("antes de cerrar el piso anterior")));
});

test("sector doble y reasignaciones; con corte se admite una sola, la del worker cortado", () => {
  const twice = evaluateOrchestrated({ ...good, assignments: [...good.assignments, row(5, 0, "mine", 2_000, 3_000, { worker: "W2", end: "stopped" })] });
  assert.ok(twice.motivos.some((m) => m.includes("en dos manos")));
  assert.ok(twice.motivos.some((m) => m.includes("reasignación inesperada")));
  const assignments = [row(9, 0, "mine", 200, 900, { end: "expired" }), ...good.assignments];
  assert.deepEqual(evaluateOrchestrated({ ...good, test: "corte", cutWorker: "W1", interrupted: true, assignments }).motivos, []);
  assert.equal(evaluateOrchestrated({ ...good, test: "corte", cutWorker: "W2", interrupted: true, assignments }).motivos.length, 1);
});

test("restos, objetos perdidos, sector sin verificar y prueba sin hacer", () => {
  const result = evaluateOrchestrated({
    ...good, test: "corte", left: 4, collected: { "minecraft:cobblestone": 2 }, projectStatus: "running",
    sectors: [sectors[0]!, { ...sectors[1]!, status: "mined" }],
  });
  for (const text of ["quedan 4 bloques", "recogidos 2 de 3", "sin verificar", "no se llegó a hacer", "quedó \"running\""]) {
    assert.ok(result.motivos.some((m) => m.includes(text)), `${text}: ${result.motivos.join("; ")}`);
  }
});

test("la cuenca deja paredes hasta la superficie y solo vacía encima del área", () => {
  const box = sunken(arena(0, 16, 5), 20);
  assert.deepEqual([box.min.y, box.max.y], [38, 42]);
  const { stone, air } = surroundings(box);
  assert.deepEqual(stone, { min: { x: -8, y: 30, z: -8 }, max: { x: 23, y: 62, z: 23 } });
  assert.deepEqual(air[1], { min: { x: 0, y: 43, z: 0 }, max: { x: 15, y: 62, z: 15 } });
  assert.equal(surroundings(arena(0, 16, 5)).air.length, 1);
});

test("el relevo admite una reasignación del cortado y exige que otro termine su sector", () => {
  const expired = row(9, 0, "mine", 200, 900, { end: "expired" });
  const relieved = { ...good, test: "relevo" as const, cutWorker: "W1", interrupted: true,
    assignments: [expired, { ...good.assignments[0]!, worker: "W2" }, ...good.assignments.slice(1)],
    server: [broke(2_000, 42, "W2"), broke(5_300, 38, "W2"), broke(7_000, 37)] };
  assert.deepEqual(evaluateOrchestrated(relieved).motivos, []);
  const alone = evaluateOrchestrated({ ...good, test: "relevo", cutWorker: "W1", interrupted: true, assignments: [expired, ...good.assignments] });
  assert.ok(alone.motivos.some((m) => m.includes("nadie relevó a W1")));
  const none = evaluateOrchestrated({ ...good, test: "relevo", cutWorker: "W1", interrupted: true });
  assert.ok(none.motivos.some((m) => m.includes("no hubo relevo")));
});

test("depósito: lo anotado coincide con los cofres y cada cosa está en su categoría", () => {
  const chest = (category: "stone" | "valuables", items: Record<string, number>) => ({ category, items });
  const storage = {
    chests: [chest("stone", { "minecraft:cobblestone": 128 }), chest("stone", { "minecraft:cobblestone": 500 }), chest("valuables", { "minecraft:coal": 7 })],
    registered: { "minecraft:cobblestone": 628, "minecraft:coal": 7 }, waited: null,
  };
  assert.deepEqual(evaluateOrchestrated({ ...good, storage }).motivos, []);
  assert.deepEqual(evaluateOrchestrated({ ...good, test: "cofre-lleno", storage }).motivos, []);
  const motivos = (test: "ninguna" | "cofre-lleno" | "cofres-llenos", changed: Partial<typeof storage>) =>
    evaluateOrchestrated({ ...good, test, storage: { ...storage, ...changed } }).motivos;
  assert.ok(motivos("ninguna", { registered: { "minecraft:cobblestone": 564, "minecraft:coal": 7 } })[0]!.includes("anotó 564"));
  assert.ok(motivos("ninguna", { chests: [chest("stone", { "minecraft:cobblestone": 628, "minecraft:coal": 7 })] })[0]!.includes("en un cofre de stone"));
  assert.ok(motivos("cofre-lleno", { chests: [chest("stone", { "minecraft:cobblestone": 628 }), chest("stone", {}), chest("valuables", { "minecraft:coal": 7 })] })
    .some((m) => m.includes("segundo cofre")));
  assert.ok(motivos("cofres-llenos", {}).some((m) => m.includes("ningún worker esperó")));
  assert.deepEqual(motivos("cofres-llenos", { waited: { worker: "W1", seconds: 20 } } as never), []);
});

test("paredes: solo mineral y piedra, por quien excava el sector pegado, y la piedra puesta cuenta como recogida", () => {
  const event = (type: "break" | "place", x: number, state: string, ms = 2_000, player = "W1"): ServerEvent =>
    ({ type, pos: [x, 38, 3], player, ms, cancelled: false, state });
  const walls = { open: [], mustBreak: [{ x: 447, y: 38, z: 3 }], unplugged: [] };
  const server = [...good.server, event("break", 447, "minecraft:iron_ore"), event("break", 447, "minecraft:gravel", 2_100),
    event("place", 447, "minecraft:cobblestone", 2_200)];
  const run = { ...good, walls, server, drops: { "minecraft:cobblestone": 4 } };
  const clean = evaluateOrchestrated(run);
  assert.deepEqual(clean.motivos, []);
  assert.equal(clean.colocados, 1);
  // Sin paredes, lo mismo invalida.
  assert.ok(evaluateOrchestrated({ ...run, walls: null }).motivos.length >= 2);
  const bad = evaluateOrchestrated({
    ...run, walls: { open: ["447 38 3"], mustBreak: [{ x: 446, y: 38, z: 3 }], unplugged: ["465 38 3"] },
    server: [...server, event("break", 447, "minecraft:stone"), event("break", 446, "minecraft:gravel"),
      event("break", 447, "minecraft:coal_ore", 5_600), event("place", 450, "minecraft:cobblestone"), event("place", 447, "minecraft:dirt")],
  });
  assert.equal(bad.fueraDelArea, 3);
  for (const text of ["2 bloques puestos", "sin piedra", "sin tapar", "sin sacar"]) {
    assert.ok(bad.motivos.some((m) => m.includes(text)), `${text}: ${bad.motivos.join("; ")}`);
  }
});

test("con paredes se admiten hasta 2 objetos enganchados arriba, en el canto; en el suelo o sin paredes, no", () => {
  const lost = (y: number, n: number, walls = true) => evaluateOrchestrated({
    ...good, walls: walls ? { open: [], mustBreak: [], unplugged: [] } : null, drops: { "minecraft:coal": 5 }, collected: { "minecraft:coal": 5 - n },
    ground: { "minecraft:coal": n }, server: [...good.server, { type: "ground", pos: [450, y, 15], item: "minecraft:coal", amount: n }],
  }).motivos.length;
  assert.equal(lost(42, 1), 0);
  assert.equal(lost(42, 3), 1);
  assert.equal(lost(38, 1), 1);
  assert.equal(lost(42, 1, false), 1);
});

test("con paredes se admiten hasta 2 huecos encerrados detrás", () => {
  const run = (sealed: string[]) => evaluateOrchestrated({ ...good, walls: { open: [], mustBreak: [], unplugged: [], sealed } });
  assert.deepEqual([run(["465 42 0", "466 42 0"]).motivos.length, run(["465 42 0"]).encerrados], [0, 1]);
  assert.equal(run(["465 42 0", "466 42 0", "467 42 0"]).motivos.length, 1);
});

test("lo que queda o caduca dentro de un hueco encerrado se tolera; en cualquier otro sitio, no", () => {
  const run = (pos: [number, number, number]) => evaluateOrchestrated({
    ...good, walls: { open: [], mustBreak: [], unplugged: [], sealed: ["465 40 -1"] }, drops: { "minecraft:coal": 5 },
    collected: { "minecraft:coal": 2 }, despawned: { "minecraft:coal": 3 },
    server: [...good.server, { type: "despawn", pos, item: "minecraft:coal", amount: 3 }],
  }).motivos.length;
  const lying = evaluateOrchestrated({
    ...good, walls: { open: [], mustBreak: [], unplugged: [], sealed: ["465 40 -1"] }, drops: { "minecraft:coal": 5 },
    collected: { "minecraft:coal": 2 }, ground: { "minecraft:coal": 3 },
    server: [...good.server, { type: "ground", pos: [465, 40, -1], item: "minecraft:coal", amount: 3 }],
  });
  assert.deepEqual(lying.motivos, []);
  assert.equal(run([465, 40, -1]), 0);
  assert.equal(run([465, 40, 0]), 1);
});

test("lo que se quema solo se admite para el mineral con lava detrás, y uno por mineral", () => {
  const run = (vanished: number, ground: number, byLava: string[]) => evaluateOrchestrated({
    ...good, walls: { open: [], mustBreak: [], unplugged: [], byLava }, drops: { "minecraft:raw_iron": 5 },
    collected: { "minecraft:raw_iron": 5 - vanished - ground }, ground: { "minecraft:raw_iron": ground },
    server: ground ? [...good.server, { type: "ground", pos: [450, 38, 15], item: "minecraft:raw_iron", amount: ground }] : good.server,
  });
  assert.deepEqual([run(1, 0, ["minecraft:raw_iron"]).motivos.length, run(1, 0, ["minecraft:raw_iron"]).quemados], [0, 1]);
  assert.equal(run(2, 0, ["minecraft:raw_iron"]).motivos.length, 1);
  assert.equal(run(1, 0, []).motivos.length, 1);
  assert.equal(run(0, 1, ["minecraft:raw_iron"]).motivos.length, 1);
  assert.equal(run(1, 1, ["minecraft:raw_iron"]).motivos.length, 1);
});

test("con rampa: va antes del primer piso y solo la rompe, por su trazado, quien la tiene", () => {
  /** Como `good`, con la rampa asignada antes; el trazado va por la fila de fuera z = -1. */
  const steps = [42, 41, 40].map((y, i) => ({ x: 448 + i, y, z: -1 }));
  const before = [row(5, -1, "mine", 100, 500), row(6, -1, "verify", 500, 900)];
  const dig = (ms: number, x: number, y: number, z = -1, player = "W1"): ServerEvent =>
    ({ type: "break", pos: [x, y, z], player, ms, cancelled: false });
  const data: OrchestratedData = {
    ...good, assignments: [...before, ...good.assignments], sectors: [{ ...sectors[0]!, layer: -1 }, ...sectors],
    server: [dig(200, 448, 42), dig(300, 449, 43), ...good.server],
    ramp: { steps, blocked: [], unsupported: [] },
  };
  assert.deepEqual(evaluateOrchestrated(data).motivos, []);
  const wrong = evaluateOrchestrated({
    ...data, server: [...data.server, dig(300, 448, 41), dig(1_600, 448, 43), dig(300, 448, 42, -1, "W2")],
    ramp: { steps, blocked: ["450 40 -1"], unsupported: ["448 41 -1"] },
  });
  // La casilla bajo un peldaño no es del trazado; en el repaso y para otro worker, no hay permiso.
  assert.equal(wrong.fueraDelArea, 1);
  assert.equal(wrong.sinAsignacion, 2);
  for (const text of ["sin despejar", "sin apoyo"]) assert.ok(wrong.motivos.some((m) => m.includes(text)), wrong.motivos.join("; "));
  // Sin cerrar la rampa no se puede empezar el primer piso.
  const early = evaluateOrchestrated({ ...data, assignments: [...before, row(1, 0, "mine", 600, 5_000), ...good.assignments.slice(1)] });
  assert.ok(early.motivos.some((m) => m.includes("antes de cerrar el piso anterior")), early.motivos.join("; "));
});

test("estación de lava: lo quemado cuenta en el balance, solo piedra, y los cofres llegan a la cuota", () => {
  const stone = "minecraft:cobblestone";
  const storage = {
    chests: [{ category: "stone" as const, items: { [stone]: 2 } }], registered: { [stone]: 2 }, waited: null,
    cobbleQuota: 2, burned: { [stone]: 5 } as Record<string, number>,
  };
  const run = { ...good, storage, drops: { [stone]: 7 }, collected: { [stone]: 2 } };
  const result = evaluateOrchestrated(run);
  assert.deepEqual(result.motivos, []);
  assert.deepEqual([result.destruidas, result.quemados], [5, 0]);
  const motivos = (changed: Partial<typeof storage>, extra: Partial<OrchestratedData> = {}) =>
    evaluateOrchestrated({ ...run, storage: { ...storage, ...changed }, ...extra }).motivos;
  assert.ok(motivos({ burned: {} }).some((m) => m.includes("no se quemó nada")));
  assert.ok(motivos({ cobbleQuota: 3 }).some((m) => m.includes("no llega a la cuota")));
  const coal = { [stone]: 5, "minecraft:coal": 1 };
  const drops = { [stone]: 7, "minecraft:coal": 1 };
  assert.ok(motivos({ burned: coal }, { drops }).some((m) => m === "se quemaron 1 de minecraft:coal"));
  // Lo que se llevó la lava de las paredes no es cosa de la estación.
  const walls = { open: [], mustBreak: [], unplugged: [], byLava: ["minecraft:coal"] };
  assert.deepEqual(motivos({ burned: coal }, { drops, walls }), []);
  // Con los cofres llenos de relleno, todo va a la lava y nadie espera.
  assert.deepEqual(motivos({ chests: [{ category: "stone", items: {} as Record<string, number> } as never], registered: {} as never, burned: { [stone]: 7 } },
    { test: "cofres-llenos", collected: {} }), []);
});

test("dos picos: cada tipo de piedra se cuenta aparte, con su cuota", () => {
  const [stone, cobble] = ["minecraft:stone", "minecraft:cobblestone"];
  const storage = {
    chests: [{ category: "stone" as const, items: { [stone]: 3, [cobble]: 2 } }], registered: { [stone]: 3, [cobble]: 2 }, waited: null,
    stoneQuota: 3, cobbleQuota: 2, burned: { [stone]: 4, [cobble]: 1 } as Record<string, number>,
  };
  const run = { ...good, storage, drops: { [stone]: 7, [cobble]: 3 }, collected: { [stone]: 3, [cobble]: 2 } };
  const result = evaluateOrchestrated(run);
  assert.deepEqual(result.motivos, []);
  assert.equal(result.destruidas, 5);
  // El total cuadra pero los tipos no: no vale.
  const mixed = evaluateOrchestrated({ ...run, drops: { [stone]: 6, [cobble]: 4 } }).motivos;
  assert.ok(mixed.some((m) => m.startsWith(`${stone}: recogidos 7 de 6`)) && mixed.some((m) => m.startsWith(`${cobble}: recogidos 3 de 4`)), mixed.join("; "));
  assert.ok(evaluateOrchestrated({ ...run, storage: { ...storage, stoneQuota: 4 } }).motivos.some((m) => m.includes(`${stone} en los cofres (3)`)));
});

test("compactado: un bloque vale 9, sueltos como mucho 8 por viaje y al menos un bloque", () => {
  const [stone, coal, block] = ["minecraft:cobblestone", "minecraft:coal", "minecraft:coal_block"];
  const items = { [stone]: 2, [coal]: 8, [block]: 3 } as Record<string, number>;
  const storage = {
    chests: [{ category: "stone" as const, items: { [stone]: 2 } }, { category: "valuables" as const, items: { [coal]: 8, [block]: 3 } }],
    registered: items, waited: null, compacting: true,
  };
  const trip = { deposit: { reason: "sector", free: 30 } };
  const workers = good.workers.map((w, i) => i ? w : { ...w, ticks: [...w.ticks, { ...w.ticks[0]!, ...trip }] });
  const run = { ...good, workers, storage, drops: { [stone]: 2, [coal]: 36 }, collected: { [stone]: 2, [coal]: 9, [block]: 3 } };
  const result = evaluateOrchestrated(run);
  assert.deepEqual(result.motivos, []);
  assert.equal(result.compactados, 27);
  assert.ok(evaluateOrchestrated({ ...run, drops: { [stone]: 2, [coal]: 37 } }).motivos.some((m) => m.startsWith(`${coal}: recogidos 36 de 37`)));
  const changed = (valuables: Record<string, number>) => evaluateOrchestrated({ ...run,
    storage: { ...storage, chests: [storage.chests[0]!, { category: "valuables", items: valuables }] } }).motivos;
  assert.ok(changed({ [coal]: 9, [block]: 3 }).some((m) => m.includes("9 sueltos")));
  assert.ok(changed({ [coal]: 8 }).some((m) => m.includes("ningún bloque compactado")));
});

test("se toleran un par de minerales enteros, no más", () => {
  const whole = (count: number) => evaluateOrchestrated({ ...good, drops: { ...good.drops, "minecraft:coal_ore": count },
    collected: { ...good.collected, "minecraft:coal_ore": count } });
  assert.equal(whole(2).valida, true);
  assert.equal(whole(2).mineralEntero, 2);
  assert.deepEqual(whole(3).motivos, ["3 minerales enteros de 0 picados: se usó Toque de seda"]);
});

test("rampa con fluidos: solo se tolera lo que ardió junto a la lava puesta, y el corte debe caer en la rampa", () => {
  const stone = "minecraft:cobblestone";
  const steps = [42, 41].map((y, i) => ({ x: 448 + i, y, z: -1 }));
  const burned = (x: number): ServerEvent => ({ type: "burned", pos: [x, 41, -2], item: stone, amount: 1 });
  const ramp = { steps, blocked: [], unsupported: [], flooded: [], exposed: [], lava: [{ x: 449, y: 41, z: -2 }] };
  const before = [row(5, -1, "mine", 100, 500), row(6, -1, "verify", 500, 900)];
  const data: OrchestratedData = {
    ...good, ramp, test: "rampa-fluidos", assignments: [...before, ...good.assignments], sectors: [{ ...sectors[0]!, layer: -1 }, ...sectors],
    drops: { [stone]: 4 }, server: [...good.server, burned(450)],
  };
  const result = evaluateOrchestrated(data);
  assert.deepEqual(result.motivos, []);
  assert.deepEqual([result.quemadosRampa, result.quemados], [1, 0]);
  // Lo que arde lejos de la lava puesta no se tolera.
  assert.ok(evaluateOrchestrated({ ...data, server: [...good.server, burned(460)] }).motivos.some((m) => m.includes("recogidos 3 de 4")));
  const wet = evaluateOrchestrated({ ...data, ramp: { ...ramp, flooded: ["448 42 -1"], exposed: ["449 41 -2"] } }).motivos;
  for (const text of ["con fluido", "sin tapar ni aislar"]) assert.ok(wet.some((m) => m.includes(text)), wet.join("; "));
  const cut = { ...data, test: "corte" as const, cutWorker: "W1", interrupted: true };
  assert.ok(evaluateOrchestrated(cut).motivos.includes("el corte no cayó durante la rampa"));
  assert.deepEqual(evaluateOrchestrated({ ...cut, assignments: [row(4, -1, "mine", 50, 90, { end: "expired" }), ...data.assignments] }).motivos, []);
});

test("las dos partes de un reinicio se suman, y en el suelo queda solo lo del final", () => {
  const part = (drops: number, ground: number) => ({ ticks: 10, seconds: 1, breaks: drops, msptP95: drops, msptMax: ground,
    drops: { "minecraft:cobblestone": drops }, ground: { "minecraft:cobblestone": ground }, despawned: {}, pickupAge: null, pickupTimer: null });
  const whole = joinSummaries(part(5, 2), part(3, 1));
  assert.deepEqual([whole.breaks, whole.msptP95, whole.msptMax], [8, 5, 2]);
  assert.deepEqual(whole.drops, { "minecraft:cobblestone": 8 });
  assert.deepEqual(whole.ground, { "minecraft:cobblestone": 1 });
});
