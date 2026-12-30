import { loadReasons, lostTicks, rttReason, wrongHaste, type ClientTick, type ItemCounts, type PluginSummary, type RunData, type ServerEvent } from "./metrics.ts";
import { PASS_HEIGHT, TEAM_TERRAIN, teamTerrain, volume, type Box } from "./terrain.ts";

/** Ancho de la franja de cada worker y fondo de sus sectores. */
const STRIP = 16;
export const MAX_WORKERS = (TEAM_TERRAIN.box.max.x - TEAM_TERRAIN.box.min.x + 1) / STRIP;

/** Las primeras `count` franjas del área del equipo. */
export function strips(count: number, height = PASS_HEIGHT): Box[] {
  const { min, max } = teamTerrain(height).box;
  return Array.from({ length: count }, (_, i) => ({
    min: { ...min, x: min.x + STRIP * i }, max: { ...max, x: min.x + STRIP * (i + 1) - 1 },
  }));
}

export const sectorsOf = ({ min, max }: Box): Box[] => Array.from({ length: (max.z - min.z + 1) / STRIP }, (_, i) => ({
  min: { ...min, z: min.z + STRIP * i }, max: { ...max, z: min.z + STRIP * (i + 1) - 1 },
}));

/**
 * ¿Se puede empezar la pasada `pass` (desde 1)? El piso anterior completo debe estar terminado y verificado:
 * `verified` son los pisos que cada worker ha dado por limpios.
 */
export const mayStart = (pass: number, verified: readonly number[]): boolean => verified.every((n) => n >= pass - 1);

/** La caja partida en pisos de arriba abajo: de `PASS_HEIGHT` y el último con lo que sobre. */
export const floors = ({ min, max }: Box): Box[] => Array.from({ length: Math.ceil((max.y - min.y + 1) / PASS_HEIGHT) }, (_, i) => {
  const top = max.y - PASS_HEIGHT * i;
  return { min: { ...min, y: Math.max(min.y, top - PASS_HEIGHT + 1) }, max: { ...max, y: top } };
});

/** `--lento=W3:30`: qué worker (desde 0) se para y cuántos segundos tras cada sector. */
export function parseSlow(value: string, count: number): { readonly worker: number; readonly seconds: number } {
  const match = /^W(\d+):(\d+)$/.exec(value);
  const worker = Number(match?.[1]) - 1;
  if (!match || worker < 0 || worker >= count) throw new Error(`--lento debe ser Wn:segundos, con n entre 1 y ${count}`);
  return { worker, seconds: Number(match[2]) };
}

export const teamBox = (boxes: readonly Box[]): Box => ({ min: boxes[0]!.min, max: boxes.at(-1)!.max });

/** La caja en el formato de los mensajes al cliente. */
export const corners = ({ min, max }: Box): number[] => [min.x, min.y, min.z, max.x, max.y, max.z];

/** Adapta la línea de comandos que dejó Gradle a un worker: su canal, su carpeta y su nombre. */
export function gameCommand(template: readonly string[], controlPort: number, gameDir: string, name: string): string[] {
  const args = template.map((arg) => arg.startsWith("-Dbench.control=") ? `-Dbench.control=${controlPort}` : arg);
  const dir = args.indexOf("--gameDir");
  if (dir < 0 || !template.some((arg) => arg.startsWith("-Dbench.control="))) throw new Error("La línea de comandos del juego no es la esperada");
  args[dir + 1] = gameDir;
  return [...args, "--username", name];
}

/** El juego que solo mira: sin runner el mod no hace nada; entra directo al servidor, sin la latencia simulada, y en una ventana mayor. */
export function watcherCommand(template: readonly string[], serverPort: number, gameDir: string, name: string): string[] {
  const args = gameCommand(template, 0, gameDir, name);
  for (const [option, value] of [["--quickPlayMultiplayer", `127.0.0.1:${serverPort}`], ["--width", "1280"], ["--height", "720"]] as const) {
    const at = args.indexOf(option);
    if (at < 0) throw new Error(`Falta ${option} en la línea de comandos del juego`);
    args[at + 1] = value;
  }
  return args;
}

export interface WorkerData {
  readonly name: string;
  readonly strip: Box;
  readonly ticks: readonly ClientTick[];
  readonly startNanos: number;
  readonly endNanos: number;
  readonly complete: boolean;
  readonly abandoned: number;
  /** Bloques que quedan en su franja según el mundo. */
  readonly left: number;
  /** Retirado por RCON al acabar cada sector más lo que tiene al final. */
  readonly collected: ItemCounts;
  readonly freeSlots: number;
  /** Cuándo empezó cada pasada, terminó sus sectores y dio el piso por limpio, en segundos desde el arranque. */
  readonly passes: readonly PassTimes[];
  /** Tiempo con el juego cerrado a propósito: ahí no faltan ticks. */
  readonly offSeconds?: number;
}

export interface PassTimes { readonly inicio: number; readonly fin: number | null; readonly piso: number | null }

/** El cierre de un piso: cuándo lo comprobó el runner y cuántas roturas llevaba entonces el servidor. */
export interface FloorClose { readonly cerrado: number; readonly roturas: number }

export interface TeamData {
  readonly workers: readonly WorkerData[];
  readonly floors: readonly FloorClose[];
  readonly server: readonly ServerEvent[];
  readonly plugin: PluginSummary;
  readonly rtt: RunData["rtt"];
  /** En bytes. */
  readonly lowestFree: number;
}

export interface WorkerMetrics {
  readonly nombre: string;
  readonly bloquesPorSegundo: number;
  readonly segundos: number;
  readonly roturas: number;
  readonly fuera: number;
  readonly paquetesPorSegundo: number;
  readonly recogidos: number;
  readonly abandonos: number;
  readonly restos: number;
  readonly segundosEspera: number;
  readonly segundosRepaso: number;
  readonly segundosPausa: number;
  readonly bloquesPorSegundoSinEspera: number;
  readonly pasadas: readonly PassTimes[];
}

export const TESTS = ["ninguna", "pausa", "visita", "corte", "visita-pausa", "visita-corte", "rampa", "lleno", "deposito-corte"] as const;
export type Test = typeof TESTS[number];

/** Un traslado: los ticks seguidos en estado `NAVIGATING`. */
export interface Travel {
  readonly segundos: number;
  readonly bloques: number;
  readonly paquetesPorSegundo: number;
}

/** Cómo fue la interrupción de una prueba, en segundos desde el arranque y bloques. */
export interface Interruption {
  readonly tipo: Test;
  readonly pedida: number | null;
  readonly tardoEnSoltarse: number | null;
  readonly duracion: number | null;
  readonly distanciaAlRetomar: number | null;
  readonly traslados: readonly Travel[];
}

export interface InterruptionData {
  readonly tipo: Test;
  readonly ticks: readonly ClientTick[];
  readonly startNanos: number;
  readonly server: readonly ServerEvent[];
  /** `pausa`: instante del cliente en que confirmó y roturas que contó el servidor desde entonces. */
  readonly pause?: { readonly confirmedNanos: number; readonly breaks: number };
  /** `visita` y `rampa`: destino en (x, z) y, si está a otra altura, y. */
  readonly target?: readonly [number, number, number?];
  /** `corte`: cuántos ticks dejó escritos el juego que se mató. */
  readonly cutAt?: number;
  /** `visita-corte` y `deposito-corte`: punto de trabajo (x, z) del estado guardado, leído tras matar el juego. */
  readonly saved?: readonly [number, number];
}

/** Cuánto puede moverse estando en pausa y a qué distancia del punto de trabajo puede retomar. */
const MAX_DRIFT = 0.3;
const MAX_RESUME = 1;
/** Con el corte a medio traslado, el punto guardado tiene que quedar al menos así de lejos del lugar del corte. */
const MIN_AWAY = 5;
/** Lo picado justo antes de salir llega al servidor un viaje de red después. */
const IN_FLIGHT_NANOS = 6e8;

const flat = (a: ClientTick, x: number, z: number): number => Math.hypot(a.pos![0] - x, a.pos![2] - z);

/** Los traslados de la corrida, con lo que el servidor vio romper o colocar mientras duraban. */
function travels(ticks: readonly ClientTick[], server: readonly ServerEvent[], cutAt?: number): { traslados: Travel[]; motivos: string[] } {
  const traslados: Travel[] = [];
  let broken = 0;
  for (let i = 1; i < ticks.length; i++) {
    // Un corte separa dos traslados aunque los dos juegos estuvieran caminando.
    if (ticks[i]!.state !== "NAVIGATING" || ticks[i - 1]!.state === "NAVIGATING" && i !== cutAt) continue;
    const before = i === cutAt ? i : i - 1;
    let end = i;
    let blocks = 0;
    let sent = 0;
    for (; ticks[end]?.state === "NAVIGATING" && (end === i || end !== cutAt); end++) {
      if (end > before) blocks += flat(ticks[end]!, ticks[end - 1]!.pos![0], ticks[end - 1]!.pos![2]);
      sent += ticks[end]!.sent;
    }
    const from = ticks[before]!.tNanos;
    const to = ticks[end - 1]!.tNanos;
    const seconds = (to - from) / 1e9;
    traslados.push({ segundos: round(seconds), bloques: round(blocks), paquetesPorSegundo: round(sent / seconds, 1) });
    broken += server.filter((e) => e.type === "break" && e.tNanos! > from + IN_FLIGHT_NANOS && e.tNanos! <= to).length;
    i = end - 1;
  }
  const placed = server.filter((e) => e.type === "place").length;
  return {
    traslados,
    motivos: [broken > 0 && `${broken} roturas durante un traslado`, placed > 0 && `${placed} bloques colocados`].filter((r) => r !== false),
  };
}

export function evaluateInterruption(data: InterruptionData): { readonly prueba: Interruption; readonly motivos: string[] } {
  const { tipo, ticks, startNanos } = data;
  const moved = travels(ticks, data.server, data.cutAt);
  const none = { tipo, pedida: null, tardoEnSoltarse: null, duracion: null, distanciaAlRetomar: null, traslados: moved.traslados };
  // `lleno` no interrumpe nada desde fuera: sus viajes los juzga `evaluateDeposit`.
  if (tipo === "ninguna" || tipo === "lleno") return { prueba: none, motivos: moved.motivos };
  const reasons = [...moved.motivos];
  const from = (index: number, match: (t: ClientTick) => boolean) => index < 0 ? -1 : ticks.findIndex((t, i) => i >= index && match(t));
  const visit = tipo.startsWith("visita") || tipo === "rampa";
  const killed = tipo === "corte" || tipo === "deposito-corte";
  const asked = killed ? data.cutAt! - 1 : ticks.findIndex((t) => t.order === (visit ? "visita" : "pausar"));
  // Tras un corte no hay nada que soltar: el último tick escrito hace de punto de trabajo.
  const released = killed ? data.cutAt! : from(asked, (t) => visit ? t.activity === "visita" : t.state === "PAUSED");
  // Con la visita cortada, lo que hay que retomar es lo del juego nuevo.
  const resumed = from(tipo === "visita-corte" ? data.cutAt! : released, (t) => t.state === "MINING");
  const seconds = (a: number, b: number) => round((ticks[b]!.tNanos - ticks[a]!.tNanos) / 1e9);
  const work = released > 0 ? ticks[released - 1]! : null;
  const point = data.saved ?? (work ? [work.pos![0], work.pos![2]] as const : null);
  const distance = point && resumed >= 0 ? round(flat(ticks[resumed]!, ...point)) : null;
  if (distance === null) reasons.push("la interrupción no llegó a soltar y retomar la excavación");
  else if (distance >= MAX_RESUME) reasons.push(`retomó a ${distance} bloques del punto de trabajo`);

  if (data.pause) {
    const still = ticks.filter((t) => t.state === "PAUSED" && t.tNanos >= data.pause!.confirmedNanos);
    const drift = Math.max(0, ...still.map((t) => flat(t, still[0]!.pos![0], still[0]!.pos![2])));
    if (still.length === 0) reasons.push("no hay ticks en pausa tras la confirmación");
    if (drift > MAX_DRIFT) reasons.push(`se movió ${round(drift)} bloques en pausa`);
    if (data.pause.breaks > 0) reasons.push(`rompió ${data.pause.breaks} bloques en pausa`);
  }
  if (tipo === "deposito-corte") {
    if (ticks[data.cutAt! - 1]!.state !== "DEPOSITING") reasons.push("el corte no cayó en un traspaso");
    if (!ticks.slice(data.cutAt!).some((t) => t.state === "DEPOSITING")) reasons.push("no terminó de depositar al volver");
  }
  if (tipo === "visita-corte") {
    // La visita se pierde: no se exige llegar, sino que el corte fuera en la ida y volver andando desde allí.
    const cut = ticks[data.cutAt! - 1]!;
    if (cut.state !== "NAVIGATING") reasons.push("el corte no cayó en un traslado");
    if (work && flat(work, ...data.saved!) >= MAX_RESUME) reasons.push("el punto guardado no era el de trabajo");
    if (flat(cut, ...data.saved!) < MIN_AWAY) reasons.push("el punto guardado era el lugar del corte");
    if (!ticks.slice(data.cutAt!, resumed).some((t) => t.activity === "regresa")) reasons.push("no volvió andando al punto de trabajo");
  } else if (data.target) {
    const [x, z, y] = data.target;
    const there = (t: ClientTick) => flat(t, x, z) < MAX_RESUME / 2 && (y === undefined || Math.abs(t.pos![1] - y) < 0.6);
    if (!ticks.slice(Math.max(0, released), resumed).some(there)) reasons.push("no llegó al destino de la visita");
  }
  if (tipo === "visita-pausa" && ticks[ticks.findIndex((t) => t.order === "pausar") - 1]?.state !== "NAVIGATING") {
    reasons.push("la pausa no cayó en un traslado");
  }
  return {
    prueba: {
      ...none,
      pedida: asked < 0 ? null : round((ticks[asked]!.tNanos - startNanos) / 1e9),
      tardoEnSoltarse: killed || released < 0 ? null : seconds(asked, released),
      // `duracion` va de soltar la excavación a retomarla, con la pausa o el corte incluidos.
      duracion: resumed < 0 ? null : seconds(released - (killed ? 1 : 0), resumed),
      distanciaAlRetomar: distance,
    },
    motivos: reasons,
  };
}

/** Posición en la respuesta de `data get entity <jugador> Pos`. */
export function parsePosition(reply: string): [number, number, number] {
  const found = /\[(-?[\d.]+)d, (-?[\d.]+)d, (-?[\d.]+)d\]/.exec(reply);
  if (!found) throw new Error(`Respuesta inesperada de la posición: ${reply}`);
  return [Number(found[1]), Number(found[2]), Number(found[3])];
}

/** Lo que exigen las pruebas de un solo worker además de lo habitual: nada sin picar, fuera del área ni sin recoger. */
export function completeness({ restos, fueraDelArea, objetos }: TeamMetrics): string[] {
  return [
    restos > 0 && `quedan ${restos} bloques sin picar`,
    fueraDelArea > 0 && `${fueraDelArea} roturas fuera del área`,
    ...Object.entries(objetos).map(([type, o]) => o.recogidos !== o.soltados && `${type}: recogidos ${o.recogidos} de ${o.soltados}`),
  ].filter((reason) => reason !== false);
}

export interface FloorMetrics extends FloorClose {
  readonly y: [number, number];
  /** Roturas por debajo de este piso hechas antes de cerrarlo. */
  readonly adelantadas: number;
}

export interface TeamMetrics {
  readonly pisos: FloorMetrics[];
  readonly valida: boolean;
  readonly motivos: string[];
  readonly workers: WorkerMetrics[];
  readonly restos: number;
  readonly fueraDelArea: number;
  readonly objetos: Record<string, { readonly soltados: number; readonly recogidos: number; readonly suelo: number; readonly desaparecidos: number; readonly perdidos: number }>;
  readonly tps: number;
  readonly msptP95: number;
  readonly msptMax: number | null;
  readonly memoriaLibreMinimaGB: number;
  readonly bloquesPorSegundoSumados: number;
  readonly segundos: number;
  readonly rttMs: number[];
}

const inside = ({ min, max }: Box, [x, y, z]: readonly [number, number, number]): boolean =>
  x >= min.x && x <= max.x && y >= min.y && y <= max.y && z >= min.z && z <= max.z;

const round = (value: number, digits = 2): number => Number(value.toFixed(digits));

/** Segundos en que la actividad registrada fue `activity`. */
const spent = (ticks: readonly ClientTick[], activity: string): number =>
  ticks.reduce((sum, t, i) => i > 0 && t.activity === activity ? sum + (t.tNanos - ticks[i - 1]!.tNanos) / 1e9 : sum, 0);

export function evaluateTeam(run: TeamData): TeamMetrics {
  const breaks = run.server.filter((e) => e.type === "break" && !e.cancelled);
  const area = teamBox(run.workers.map((w) => w.strip));
  const reasons: (string | false)[] = [];
  const workers = run.workers.map((w): WorkerMetrics => {
    const seconds = (w.endNanos - w.startNanos) / 1e9;
    const own = breaks.filter((e) => e.player === w.name);
    // Posiciones distintas: con Orey una misma posición puede romperse dos veces.
    const broken = new Set(own.filter((e) => inside(w.strip, e.pos)).map((e) => e.pos.join())).size;
    const outside = own.filter((e) => !inside(w.strip, e.pos)).length;
    const cleared = volume(w.strip) - w.left;
    const lost = lostTicks(w.ticks.length, seconds - (w.offSeconds ?? 0));
    const haste = wrongHaste(w.ticks, true);
    const waited = spent(w.ticks, "espera");
    const paused = spent(w.ticks, "pausa");
    reasons.push(
      lost && `${w.name}: ${lost}`,
      haste && `${w.name}: ${haste}`,
      !w.complete && `${w.name} no terminó su franja`,
      broken < cleared && `${w.name}: el plugin cuenta ${broken} bloques y el mundo ${cleared}`,
      outside > 0 && `${w.name} rompió ${outside} fuera de su franja`,
      w.freeSlots === 0 && `${w.name}: el inventario se llenó`,
      cleared === 0 && `${w.name} no rompió ningún bloque`,
    );
    return {
      nombre: w.name,
      bloquesPorSegundo: round(cleared / seconds),
      segundos: round(seconds),
      roturas: broken,
      fuera: outside,
      paquetesPorSegundo: round(w.ticks.reduce((sum, t) => sum + t.sent, 0) / seconds, 1),
      recogidos: Object.values(w.collected).reduce((sum, n) => sum + n, 0),
      abandonos: w.abandoned,
      restos: w.left,
      segundosEspera: round(waited),
      segundosRepaso: round(spent(w.ticks, "repaso")),
      segundosPausa: round(paused),
      bloquesPorSegundoSinEspera: round(cleared / (seconds - waited - paused)),
      pasadas: w.passes,
    };
  });

  // El estado del servidor cuenta las roturas en el mismo orden en que las anota.
  const levels = floors(area);
  const closes = run.floors.map((close, i): FloorMetrics => {
    const { min, max } = levels[i]!;
    return { y: [min.y, max.y], ...close, adelantadas: breaks.slice(0, close.roturas).filter((e) => e.pos[1] < min.y).length };
  });
  reasons.push(
    closes.length < levels.length && `solo se cerraron ${closes.length} pisos de ${levels.length}`,
    ...closes.map((f, i) => f.adelantadas > 0 && `${f.adelantadas} roturas bajo el piso ${i + 1} antes de cerrarlo`),
  );

  const { plugin } = run;
  const despawned = plugin.despawned;
  const types = new Set([plugin.drops, plugin.ground, despawned, ...run.workers.map((w) => w.collected)].flatMap((counts) => Object.keys(counts)));
  const objects = Object.fromEntries([...types].sort().map((type) => {
    const soltados = plugin.drops[type] ?? 0;
    const recogidos = run.workers.reduce((sum, w) => sum + (w.collected[type] ?? 0), 0);
    const suelo = plugin.ground[type] ?? 0;
    const desaparecidos = despawned[type] ?? 0;
    return [type, { soltados, recogidos, suelo, desaparecidos, perdidos: soltados - recogidos - suelo - desaparecidos }];
  }).filter(([, o]) => Object.values(o as object).some((n) => n !== 0)));

  const tps = plugin.ticks / plugin.seconds;
  const motivos = [...loadReasons(tps, plugin.msptP95), rttReason(run.rtt), ...reasons].filter((reason) => reason !== false);
  return {
    pisos: closes,
    valida: motivos.length === 0,
    motivos,
    workers,
    restos: run.workers.reduce((sum, w) => sum + w.left, 0),
    fueraDelArea: breaks.filter((e) => !inside(area, e.pos)).length,
    objetos: objects,
    tps: round(tps),
    msptP95: round(plugin.msptP95),
    msptMax: plugin.msptMax === undefined ? null : round(plugin.msptMax),
    memoriaLibreMinimaGB: round(run.lowestFree / 2 ** 30, 1),
    bloquesPorSegundoSumados: round(workers.reduce((sum, w) => sum + w.bloquesPorSegundo, 0)),
    segundos: round((Math.max(...run.workers.map((w) => w.endNanos)) - Math.min(...run.workers.map((w) => w.startNanos))) / 1e9),
    rttMs: run.rtt.measured.map((ms) => round(ms, 1)),
  };
}
