/** Percentil con interpolación lineal. */
export function percentile(values: readonly number[], p: number): number {
  if (values.length === 0) throw new Error("Sin datos");
  const sorted = [...values].sort((a, b) => a - b);
  const position = (sorted.length - 1) * (p / 100);
  const low = Math.floor(position);
  const a = sorted[low]!;
  const b = sorted[Math.min(low + 1, sorted.length - 1)]!;
  return a + (b - a) * (position - low);
}

export const median = (values: readonly number[]): number => percentile(values, 50);
