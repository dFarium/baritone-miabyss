import type { ProfileName } from "./network.ts";
import type { TERRAINS } from "./terrain.ts";

export type ControllerName = "rafaga" | "baritone-base" | "baritone-ajustado" | "propio";

export interface Scenario {
  readonly id: string;
  readonly controller: ControllerName;
  readonly haste: boolean;
  readonly profile: ProfileName;
  readonly terrain: keyof typeof TERRAINS;
  readonly seconds: number;
  /** Ancho del carril; solo para `propio`. */
  readonly width?: number;
  /** Alto de la pasada; solo para `propio`. Por defecto, 3. */
  readonly height?: number;
  /** Los bloques sueltan objetos y al final se cuenta lo recogido. */
  readonly drops?: boolean;
  /**
   * Cada cuántos segundos el runner retira por RCON lo recogido, para que el inventario no se llene.
   * Simula ir a depositar, pero sin el tiempo ni los desplazamientos que costaría.
   */
  readonly drainSeconds?: number;
}

const scenario = (controller: ControllerName, haste: boolean, profile: ProfileName): Scenario => ({
  id: `${controller}-${haste ? "haste2" : "sinhaste"}-${profile}ms`,
  controller, haste, profile, terrain: "piedra",
  // Con Haste II, Baritone se mide durante una poción entera.
  seconds: haste && controller !== "rafaga" ? 180 : 60,
});

/** Carriles de `width` de ancho. En `sector` la ventana es solo un tope: termina al quedar vacío. */
const lanes = (width: number, terrain: Scenario["terrain"], profile: ProfileName = "245", haste = true): Scenario => ({
  id: `propio${width}-${terrain}-${haste ? "haste2" : "sinhaste"}-${profile}ms`, controller: "propio", width, haste, profile, terrain,
  seconds: terrain === "sector" ? 240 : 60,
});

/** Vacía `profundo` entero, pasada tras pasada. La ventana es solo un tope. */
const deep = (width: number, height: number): Scenario => ({
  id: `propio${width}x${height}-profundo-haste2-245ms`, controller: "propio", width, height, haste: true, profile: "245", terrain: "profundo", seconds: 420,
});

/** Fase B, con pasadas de 5 de alto. Los anchos 3 y 5 sin objetos ya están en la fase H. */
const pickup = (width: number): Scenario => ({ ...deep(width, 5), id: `propio${width}x5-recogida-haste2-245ms`, terrain: "recogida", drops: true, seconds: 180 });

const RTTS = ["0", "245"] as const;

export const PHASES: Record<string, readonly Scenario[]> = {
  A: RTTS.flatMap((rtt) => [
    scenario("rafaga", true, rtt),
    ...(["baritone-base", "baritone-ajustado"] as const).flatMap((c) => [scenario(c, true, rtt), scenario(c, false, rtt)]),
  ]),
  // Prototipo del controlador propio: ritmo, limpieza completa y minerales, antes de la fase B.
  P: [lanes(3, "piedra"), lanes(3, "sector"), lanes(3, "mineral"), lanes(3, "piedra", "245", false)],
  // Ancho por alto de la pasada, con varias pasadas seguidas.
  H: [deep(3, 3), deep(3, 5), deep(5, 3), deep(5, 5)],
  B: [
    pickup(3), pickup(5), deep(1, 5), deep(7, 5),
    { ...deep(3, 5), id: "propio3x5-vetas-haste2-245ms", terrain: "vetas" },
    // Una poción entera: `profundo` da para unos 230 s.
    { ...deep(3, 5), id: "propio3x5-pocion-haste2-245ms", seconds: 180 },
  ],
  // Red: el carril elegido con otras latencias y con jitter. La referencia a 245 ms es la fase D.
  C: (["100", "350", "245j20", "245j60"] as const).map((profile) => ({ ...deep(3, 5), id: `propio3x5-profundo-haste2-${profile}ms`, profile })),
  // Servidores: el mismo escenario para todos; la variante se elige con `--variante`.
  D: [deep(3, 5)],
  // Recogida en cada servidor: la prueba de la fase B con el carril elegido.
  R: [pickup(3)],
  // Jitter con vetas: el mineral tarda más de un tick, y la separación entre empezar y acabar puede llegar cambiada.
  J: (["245j20", "245j60"] as const).map((profile) => ({ ...pickup(3), id: `propio3x5-recogida-haste2-${profile}ms`, profile })),
  // Objetos que esperan minutos en el suelo y pueden desaparecer a los 5. Se esperan unos 680 s.
  G: [{ ...pickup(3), id: "propio3x5-grande-haste2-245ms", terrain: "grande", seconds: 900, drainSeconds: 20 }],
};
