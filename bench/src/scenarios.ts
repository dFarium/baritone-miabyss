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
};
