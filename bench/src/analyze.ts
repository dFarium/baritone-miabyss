import { median, percentile } from "./stats.ts";

export interface ProbeEvent { readonly type: string; readonly tNanos: number; readonly tick: number; readonly [key: string]: unknown }

type Pos = readonly [number, number, number];

export type FlickerKind =
  /** La confirmación llegó antes que la actualización: solo visual. */
  | "A-visual"
  /** El servidor no aceptó la rotura: hubo que repetirla o el bloque quedó en pie. */
  | "B-rechazada"
  /** El servidor puso otro bloque, por ejemplo un mineral. */
  | "C-otro-bloque";

export interface Flicker {
  readonly pos: Pos;
  readonly kind: FlickerKind;
  readonly shown: string;
  readonly trigger: string;
  /** Tiempo entre la rotura en pantalla y la reaparición. */
  readonly afterMs: number;
  /** Null si el bloque no volvió a desaparecer. */
  readonly visibleMs: number | null;
}

const isAir = (state: string): boolean => /^minecraft:(cave_|void_)?air\b/.test(state);
const ms = (from: ProbeEvent, to: ProbeEvent): number => (to.tNanos - from.tNanos) / 1e6;
const block = (state: string): string => state.replace(/\[.*$/, "");

export function parseProbe(text: string): ProbeEvent[] {
  const events: ProbeEvent[] = [];
  for (const line of text.split("\n")) {
    if (!line) continue;
    try {
      events.push(JSON.parse(line) as ProbeEvent);
    } catch {
      // Una línea a medio escribir si el juego se cerró de golpe.
    }
  }
  return events.sort((a, b) => a.tNanos - b.tNanos);
}

/** Un parpadeo empieza cuando reaparece un bloque que el cliente ya había dado por roto. */
export function findFlickers(events: readonly ProbeEvent[], windowMs = 5_000): Flicker[] {
  const byPos = new Map<string, ProbeEvent[]>();
  for (const event of events) {
    if (event.type !== "blockVisible" && !(event.type === "action" && String(event.action).startsWith("START"))) continue;
    const key = String(event.pos);
    const list = byPos.get(key);
    if (list) list.push(event); else byPos.set(key, [event]);
  }
  const flickers: Flicker[] = [];
  for (const list of byPos.values()) {
    let broken: ProbeEvent | null = null;
    for (let i = 0; i < list.length; i++) {
      const event = list[i]!;
      if (event.type !== "blockVisible") continue;
      if (isAir(String(event.to))) {
        broken = event.cause === "PREDICTION" ? event : null;
        continue;
      }
      if (!broken || !isAir(String(event.from)) || ms(broken, event) > windowMs) continue;
      const rest = list.slice(i + 1);
      const goneIndex = rest.findIndex((e) => e.type === "blockVisible" && isAir(String(e.to)));
      const gone = goneIndex < 0 ? null : rest[goneIndex]!;
      const retried = rest.slice(0, goneIndex < 0 ? undefined : goneIndex).some((e) => e.type === "action");
      const same = block(String(event.to)) === block(String(broken.from));
      flickers.push({
        pos: event.pos as Pos,
        kind: !same ? "C-otro-bloque" : gone?.cause === "UPDATE" && !retried ? "A-visual" : "B-rechazada",
        shown: String(event.to),
        trigger: String(event.cause),
        afterMs: ms(broken, event),
        visibleMs: gone ? ms(event, gone) : null,
      });
      broken = null;
    }
  }
  return flickers;
}

export interface Spread { readonly n: number; readonly p5: number; readonly median: number; readonly p95: number }

export const spread = (values: readonly number[]): Spread | null => values.length === 0 ? null
  : { n: values.length, p5: percentile(values, 5), median: median(values), p95: percentile(values, 95) };

/** Desde cada acción hasta la primera confirmación que la cubre. */
export function ackLatency(events: readonly ProbeEvent[]): number[] {
  const waiting: ProbeEvent[] = [];
  const result: number[] = [];
  for (const event of events) {
    if (event.type === "action" && Number(event.seq) > 0) waiting.push(event);
    else if (event.type === "ack") {
      while (waiting.length > 0 && Number(waiting[0]!.seq) <= Number(event.seq)) result.push(ms(waiting.shift()!, event));
    } else if (event.type === "login") waiting.length = 0;
  }
  return result;
}

export interface EntityProfile { readonly signature: string; readonly count: number; readonly example: unknown }

/** Agrupa por apariencia: tipo base, nombre, modelo y tamaño. */
export function entityProfiles(events: readonly ProbeEvent[]): EntityProfile[] {
  const groups = new Map<string, { ids: Set<number>; example: unknown }>();
  for (const event of events) {
    if (event.type !== "entity") continue;
    const data = event.data as Record<string, any>;
    const signature = [
      data.entity,
      data.name && `nombre="${data.name}"`,
      data.invisible && "invisible",
      data.item && `objeto=${data.item.model ?? data.item.id}`,
      data.equipment?.head && `cabeza=${data.equipment.head.model ?? data.equipment.head.id}`,
      data.maxHealth !== undefined && `vida=${data.maxHealth}`,
      data.scale !== undefined && `escala=${data.scale}`,
    ].filter(Boolean).join(" ");
    const group = groups.get(signature) ?? { ids: new Set<number>(), example: data };
    group.ids.add(Number(event.id));
    groups.set(signature, group);
  }
  return [...groups].map(([signature, { ids, example }]) => ({ signature, count: ids.size, example }))
    .sort((a, b) => b.count - a.count);
}

export interface ModelProfile { readonly modelo: string; readonly vistos: number; readonly muestras: number; readonly distanciaMinima: number | null }

/** Agrupa las piezas `modelengine:<mob>/<parte>` en mobs: es la seña más fiable de su identidad. */
export function modelProfiles(events: readonly ProbeEvent[]): ModelProfile[] {
  const model = new Map<number, string>();
  for (const event of events) {
    if (event.type !== "entity") continue;
    const data = event.data as { vehicle?: number; item?: { model?: string } };
    const name = /^modelengine:([^/]+)\//.exec(data.item?.model ?? "")?.[1];
    // "internal_fire" es la llama genérica de cualquier modelo, no un mob.
    if (name && name !== "internal_fire" && data.vehicle !== undefined) model.set(data.vehicle, name);
  }
  const groups = new Map<string, { ids: Set<number>; distances: number[] }>();
  for (const [id, name] of model) {
    const group = groups.get(name) ?? { ids: new Set<number>(), distances: [] };
    group.ids.add(id);
    groups.set(name, group);
  }
  for (const event of events) {
    if (event.type !== "entityTrack") continue;
    const own = event.own as number[];
    for (const [id, pos] of Object.entries(event.positions as Record<string, number[]>)) {
      const name = model.get(Number(id));
      if (name) groups.get(name)!.distances.push(Math.hypot(...pos.map((v, i) => v - own[i]!)));
    }
  }
  return [...groups].map(([modelo, { ids, distances }]) => ({
    modelo, vistos: ids.size, muestras: distances.length, distanciaMinima: distances.length ? Math.min(...distances) : null,
  }));
}

function serverTps(events: readonly ProbeEvent[]): Spread | null {
  const times = events.filter((e) => e.type === "serverTime");
  const rates: number[] = [];
  // Ventanas de 10 paquetes: uno suelto mide más la red que el servidor.
  for (let i = 10; i < times.length; i += 10) {
    const [a, b] = [times[i - 10]!, times[i]!];
    const ticks = Number(b.gameTime) - Number(a.gameTime);
    if (ticks > 0 && ticks < 1_000) rates.push(ticks / (ms(a, b) / 1_000));
  }
  return spread(rates);
}

export function summarize(events: readonly ProbeEvent[]) {
  const of = (type: string) => events.filter((e) => e.type === type);
  const unique = (values: unknown[]) => [...new Set(values.map((v) => typeof v === "string" ? v : JSON.stringify(v)))];
  const starts = of("action").filter((e) => String(e.action).startsWith("START"));
  const instant = starts.filter((e) => Number(e.progressPerTick) >= 1);
  const flickers = findFlickers(events);
  const kinds: FlickerKind[] = ["A-visual", "B-rechazada", "C-otro-bloque"];
  const damages = of("damage").map((e) => {
    const cause = events.findLast((x) => x.type === "entity" && x.id === e.causeEntity && x.tNanos <= e.tNanos);
    const data = cause?.data as Record<string, unknown> | undefined;
    return `${String(e.source)}${data ? ` por ${String(data.entity)}${data.name ? ` "${String(data.name)}"` : ""}` : ""}`;
  });
  return {
    servidor: {
      direccion: unique(of("session").map((e) => e.server)),
      versionCliente: unique(of("session").map((e) => e.minecraft)),
      brand: unique(of("brand").map((e) => e.brand)),
      paquetesConocidos: unique(of("knownPacks").flatMap((e) => e.packs as string[])),
      dimensiones: unique([...of("login"), ...of("respawn")].map((e) => e.dimension)),
      tps: serverTps(events),
    },
    minado: {
      intentos: starts.length,
      instantaneos: instant.length,
      confirmacionMs: spread(ackLatency(events)),
      parpadeos: Object.fromEntries(kinds.map((kind) => {
        const list = flickers.filter((f) => f.kind === kind);
        return [kind, {
          total: list.length,
          reaparicionMs: spread(list.map((f) => f.afterMs)),
          visibleMs: spread(list.flatMap((f) => f.visibleMs ?? [])),
        }];
      })),
      bloquesMostrados: unique(flickers.map((f) => block(f.shown))),
      avisosDeVeta: of("oreFind").length,
      mineralesRecibidos: new Set(of("blockUpdate").filter((e) => /_ore\b/.test(String(e.state))).map((e) => String(e.pos))).size,
    },
    modelos: modelProfiles(events),
    entidades: entityProfiles(events).filter((e) => !e.signature.includes("modelengine:")),
    sonidos: unique(of("sound").map((e) => e.sound)),
    danos: unique(damages),
    registro: { eventos: events.length, cierre: of("end")[0] ?? "sin cierre limpio" },
  };
}
