import { freemem } from "node:os";

/** Agotar la memoria afectaría a los demás programas del usuario: antes se cierra todo. */
const MIN_FREE = 1.5 * 2 ** 30;

/** Vigila la memoria libre y llama a `onLow` una vez si pasa 5 s seguidos por debajo del mínimo. */
export function watchMemory(onLow: (free: number) => void): { stop(): void; lowest(): number } {
  let lowest = freemem();
  let lowSeconds = 0;
  const timer = setInterval(() => {
    const free = freemem();
    lowest = Math.min(lowest, free);
    lowSeconds = free < MIN_FREE ? lowSeconds + 1 : 0;
    if (lowSeconds < 5) return;
    clearInterval(timer);
    onLow(free);
  }, 1_000);
  return { stop: () => clearInterval(timer), lowest: () => lowest };
}
