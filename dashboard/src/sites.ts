// Lo que se está escribiendo en los formularios de sitios, accesos y servidor. Una coordenada vacía es ''.
import { siteKinds } from './format';
import type { Position, SiteCategory } from './types';

export type Point = { x: number | ''; y: number | ''; z: number | '' };
export interface SiteRow {
  category: SiteCategory;
  chest: Point;
  stand: Point;
}
export interface AccessRow {
  min: Point;
  max: Point;
}
export interface SitesDraft {
  storage: SiteRow[];
  openings: AccessRow[];
  server: string;
}

export const emptyPoint = (): Point => ({ x: '', y: '', z: '' });

export const fromConfig = (config: {
  storage: { category: SiteCategory; chest: Position; stand: Position }[];
  openings: { min: Position; max: Position }[];
  server?: string | null;
}): SitesDraft => ({
  storage: config.storage.map((s) => ({ category: s.category, chest: { ...s.chest }, stand: { ...s.stand } })),
  openings: config.openings.map((o) => ({ min: { ...o.min }, max: { ...o.max } })),
  server: config.server ?? '',
});

function complete(point: Point, where: string): Position {
  const { x, y, z } = point;
  if (typeof x !== 'number' || typeof y !== 'number' || typeof z !== 'number') throw new Error(`Faltan coordenadas en ${where}.`);
  return { x, y, z };
}

/** Lo que admite la API; lanza si queda alguna coordenada sin escribir. */
export function toRequest(draft: SitesDraft) {
  return {
    storage: draft.storage.map((row, i) => {
      const where = `el sitio ${i + 1} (${siteKinds[row.category]})`;
      const stand = complete(row.stand, where);
      // En el cuarto seguro solo cuenta dónde pararse, pero la API pide las dos casillas.
      return { category: row.category, chest: row.category === 'safe' ? stand : complete(row.chest, where), stand };
    }),
    openings: draft.openings.map((row, i) => ({
      min: complete(row.min, `el acceso ${i + 1}`),
      max: complete(row.max, `el acceso ${i + 1}`),
    })),
    server: draft.server,
  };
}

/** Una línea por sitio: `x y z  x y z` (cofre y donde pararse); en el cuarto seguro basta `x y z`. */
export function parseSites(text: string, category: SiteCategory): SiteRow[] {
  const lines = text.split('\n').map((line) => line.trim()).filter(Boolean);
  return lines.map((line, i) => {
    const n = line.split(/[\s,;]+/).map(Number);
    const valid = n.every(Number.isInteger) && (n.length === 6 || (category === 'safe' && n.length === 3));
    if (!valid) throw new Error(`Línea ${i + 1}: se esperan ${category === 'safe' ? '3' : '6'} números enteros.`);
    const point = (from: number): Point => ({ x: n[from], y: n[from + 1], z: n[from + 2] });
    return { category, chest: point(0), stand: point(n.length - 3) };
  });
}
