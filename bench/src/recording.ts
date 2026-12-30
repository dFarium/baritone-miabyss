/**
 * Lector de las grabaciones de docs/20-grabacion.md: por flujo, devuelve el mundo, las entidades y el inventario en
 * cualquier tick. Vale para las del mod, la del servidor y la del reparto.
 */
import { createReadStream } from "node:fs";
import { createInterface } from "node:readline";
import { createGunzip } from "node:zlib";

export type Triple = readonly [number, number, number];

/** Una línea cualquiera; los demás campos dependen de `k`. */
export interface Line { readonly k: string; readonly t: number; readonly [field: string]: unknown }

/** Las líneas de un `.jsonl` o `.jsonl.gz`. Un proceso matado puede dejar la última a medias: se ignora. */
export async function* readLines(path: string): AsyncGenerator<Line> {
  const file = createReadStream(path);
  const input = path.endsWith(".gz") ? file.pipe(createGunzip()) : file;
  if (input !== file) file.on("error", (error) => input.destroy(error));
  let pending: string | null = null;
  for await (const text of createInterface({ input, crlfDelay: Infinity })) {
    if (pending) yield JSON.parse(pending) as Line;
    pending = text;
  }
  if (!pending) return;
  try {
    yield JSON.parse(pending) as Line;
  } catch { /* Línea cortada. */ }
}

/** Con las propiedades en orden: cliente y servidor no tienen por qué escribirlas igual. */
export function normalizeState(state: string): string {
  const open = state.indexOf("[");
  if (open < 0) return state;
  return `${state.slice(0, open)}[${state.slice(open + 1, -1).split(",").sort().join(",")}]`;
}

export interface Region { readonly min: Triple; readonly max: Triple; readonly pal: readonly string[]; readonly rle: readonly (readonly [number, number])[] }

export const inRegion = ({ min, max }: { readonly min: Triple; readonly max: Triple }, [x, y, z]: Triple): boolean =>
  x >= min[0] && x <= max[0] && y >= min[1] && y <= max[1] && z >= min[2] && z <= max[2];

interface Stored { readonly min: Triple; readonly max: Triple; readonly data: Uint16Array }

/** El índice de una casilla en el orden y, z, x de las regiones. */
const indexIn = ({ min, max }: Stored, [x, y, z]: Triple): number =>
  ((y - min[1]) * (max[2] - min[2] + 1) + (z - min[2])) * (max[0] - min[0] + 1) + (x - min[0]);

/** Los bloques conocidos. `?` (sin cargar en el cliente) cuenta como desconocido. */
export class World {
  readonly #names: string[] = ["?"];
  readonly #ids = new Map<string, number>([["?", 0]]);
  #regions: Stored[] = [];
  /** Cambios fuera de toda región. */
  readonly #loose = new Map<string, number>();

  #id(state: string): number {
    const name = normalizeState(state);
    let id = this.#ids.get(name);
    if (id === undefined) this.#ids.set(name, id = this.#names.push(name) - 1);
    return id;
  }

  region({ min, max, pal, rle }: Region): void {
    const data = new Uint16Array((max[0] - min[0] + 1) * (max[1] - min[1] + 1) * (max[2] - min[2] + 1));
    const ids = pal.map((state) => this.#id(state));
    let at = 0;
    for (const [index, count] of rle) data.fill(ids[index]!, at, at += count);
    // La misma caja otra vez (un chunk que se recarga) sustituye a la anterior.
    this.#regions = this.#regions.filter((r) => String(r.min) !== String(min) || String(r.max) !== String(max));
    this.#regions.push({ min, max, data });
  }

  set(p: Triple, state: string): void {
    const id = this.#id(state);
    let inside = false;
    for (const region of this.#regions) {
      if (!inRegion(region, p)) continue;
      region.data[indexIn(region, p)] = id;
      inside = true;
    }
    if (!inside) this.#loose.set(String(p), id);
  }

  get(p: Triple): string | undefined {
    for (let i = this.#regions.length - 1; i >= 0; i--) {
      if (!inRegion(this.#regions[i]!, p)) continue;
      const id = this.#regions[i]!.data[indexIn(this.#regions[i]!, p)]!;
      return id ? this.#names[id] : undefined;
    }
    const id = this.#loose.get(String(p));
    return id ? this.#names[id] : undefined;
  }

  /** Cada casilla conocida de las regiones, una sola vez. */
  *blocks(): Generator<readonly [Triple, string]> {
    for (const [i, region] of this.#regions.entries()) {
      const { min, max, data } = region;
      let index = 0;
      for (let y = min[1]; y <= max[1]; y++) for (let z = min[2]; z <= max[2]; z++) for (let x = min[0]; x <= max[0]; x++, index++) {
        const p: Triple = [x, y, z];
        // Manda la región más nueva que la contenga.
        if (!data[index] || this.#regions.some((later, j) => j > i && inRegion(later, p))) continue;
        yield [p, this.#names[data[index]!]!];
      }
    }
  }
}

export interface Item { readonly objeto: string; readonly n: number; readonly durabilidad?: number; readonly [field: string]: unknown }
export type Slots = Map<number, Item>;
export type Fields = Record<string, unknown>;

/** Las casillas de una lista; una con `objeto` nulo queda vacía. */
function place(slots: Slots, list: readonly Fields[]): Slots {
  for (const entry of list) {
    const { casilla, k: _, t: __, ...item } = entry;
    if (item.objeto === null) slots.delete(casilla as number);
    else slots.set(casilla as number, item as Item);
  }
  return slots;
}

/** Lo omitido no cambió; lo que desaparece llega como nulo. */
function merge(into: Fields, line: Fields): Fields {
  for (const [key, value] of Object.entries(line)) {
    if (key === "k") continue;
    if (value === null) delete into[key];
    else into[key] = value;
  }
  return into;
}

/** El estado que dejan las líneas aplicadas hasta ahora. */
export class Replay {
  t = 0;
  header: Line | null = null;
  readonly world = new World();
  /** El propio worker (líneas `t`). */
  readonly self: Fields = {};
  /** Los jugadores, según el servidor. */
  readonly players = new Map<string, Fields>();
  /** Objetos, mobs y jugadores a la vista, por id de entidad. */
  readonly entities = new Map<number, Fields>();
  /** Por jugador; el del worker que graba, con la clave "". */
  readonly inventories = new Map<string, Slots>();
  /** Por casilla `x,y,z` (servidor). */
  readonly containers = new Map<string, Slots>();
  /** El contenedor que el worker tiene abierto, o null. */
  window: Slots | null = null;

  apply(line: Line): void {
    this.t = Math.max(this.t, line.t);
    switch (line.k) {
      case "cab": this.header = line; break;
      case "region": this.world.region(line as unknown as Region); break;
      case "b": this.world.set(line.p as Triple, line.a as string); break;
      case "t": merge(this.self, line); break;
      case "tick":
        for (const [name, fields] of Object.entries((line.j ?? {}) as Record<string, Fields>)) {
          this.players.set(name, merge(this.players.get(name) ?? {}, fields));
        }
        break;
      case "e+": case "o+": this.entities.set(line.id as number, merge({}, line)); break;
      case "e": case "o": {
        const known = this.entities.get(line.id as number);
        if (known) merge(known, line);
        break;
      }
      case "e-": case "o-": this.entities.delete(line.id as number); break;
      case "mob":
        if (line.fin !== undefined) this.entities.delete(line.id as number);
        else this.entities.set(line.id as number, merge(this.entities.get(line.id as number) ?? {}, line));
        break;
      case "inv":
        // El servidor manda el inventario entero; el mod, casilla a casilla.
        if (Array.isArray(line.items)) this.inventories.set(line.jug as string, place(new Map(), line.items as Fields[]));
        else this.inventories.set("", place(this.inventories.get("") ?? new Map(), [line]));
        break;
      case "cont":
        if (Array.isArray(line.items)) this.containers.set(String(line.p), place(new Map(), line.items as Fields[]));
        else if (line.ev === "abre") this.window = new Map();
        else if (line.ev === "cierra") this.window = null;
        else if (this.window) place(this.window, line.casillas as Fields[]);
        break;
    }
  }
}

/** El estado al acabar cada tick con líneas. El objeto es siempre el mismo: quien quiera guardarlo, que lo copie. */
export async function* replay(path: string): AsyncGenerator<Replay> {
  const state = new Replay();
  let t: number | null = null;
  for await (const line of readLines(path)) {
    if (t !== null && line.t > t) yield state;
    state.apply(line);
    t = state.t;
  }
  if (t !== null) yield state;
}

/** El estado al acabar el tick `t`. */
export async function stateAt(path: string, t: number): Promise<Replay> {
  const state = new Replay();
  for await (const line of readLines(path)) {
    if (line.t > t) break;
    state.apply(line);
  }
  return state;
}
