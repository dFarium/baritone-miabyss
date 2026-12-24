import { mkdir } from "node:fs/promises";
import { join } from "node:path";
import { ensureArtifact } from "./artifacts.ts";
import { HOST, PORTS, RUNTIME_DIR, TOXIPROXY } from "./config.ts";
import { assertPortsFree, launch, waitForExit, waitUntilReady } from "./process.ts";

/** Valores de ida y vuelta en ms; `jitter` es la desviación máxima (±). */
export interface NetworkProfile { readonly rtt: number; readonly jitter: number }

export const PROFILES = {
  "0": { rtt: 0, jitter: 0 },
  "100": { rtt: 100, jitter: 0 },
  "245": { rtt: 245, jitter: 0 },
  "350": { rtt: 350, jitter: 0 },
  "245j20": { rtt: 245, jitter: 20 },
  "245j60": { rtt: 245, jitter: 60 },
} as const satisfies Record<string, NetworkProfile>;

export type ProfileName = keyof typeof PROFILES;

export interface Toxic {
  readonly name: string;
  readonly type: "latency";
  readonly stream: "upstream" | "downstream";
  readonly attributes: { readonly latency: number; readonly jitter: number };
}

/** Reparte la latencia entre ambos sentidos sin perder el milisegundo impar. */
export function toxicsFor({ rtt, jitter }: NetworkProfile): Toxic[] {
  if (rtt === 0 && jitter === 0) return [];
  const up = { latency: Math.floor(rtt / 2), jitter: Math.floor(jitter / 2) };
  const down = { latency: rtt - up.latency, jitter: jitter - up.jitter };
  return [
    { name: "up", type: "latency", stream: "upstream", attributes: up },
    { name: "down", type: "latency", stream: "downstream", attributes: down },
  ];
}

async function api(method: string, path: string, body?: unknown): Promise<unknown> {
  const response = await fetch(`http://${HOST}:${PORTS.toxiproxyApi}${path}`, {
    method,
    headers: { "User-Agent": "mining-bench/0.1", "Content-Type": "application/json" },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  const text = await response.text();
  if (!response.ok) throw new Error(`Toxiproxy ${method} ${path}: HTTP ${response.status} ${text}`);
  return text ? JSON.parse(text) : null;
}

export interface NetworkSimulator { apply(profile: NetworkProfile): Promise<void>; stop(): Promise<void> }

export async function startNetwork(): Promise<NetworkSimulator> {
  await assertPortsFree([PORTS.client, PORTS.toxiproxyApi]);
  const exe = await ensureArtifact(TOXIPROXY);
  await mkdir(RUNTIME_DIR, { recursive: true });
  const logPath = join(RUNTIME_DIR, `toxiproxy-${PORTS.toxiproxyApi}.log`);
  const proxy = launch(exe, ["-host", HOST, "-port", String(PORTS.toxiproxyApi)], RUNTIME_DIR, logPath);
  const stop = async () => { proxy.child.kill(); await waitForExit(proxy, 5_000); };
  try {
    await waitUntilReady("Toxiproxy", proxy, () => api("GET", "/proxies"), 10_000, logPath);
    await api("POST", "/proxies", {
      name: "minecraft", listen: `${HOST}:${PORTS.client}`, upstream: `${HOST}:${PORTS.server}`, enabled: true,
    });
  } catch (error) {
    await stop();
    throw error;
  }
  return {
    async apply(profile) {
      const current = await api("GET", "/proxies/minecraft/toxics") as { name: string }[];
      for (const toxic of current) await api("DELETE", `/proxies/minecraft/toxics/${toxic.name}`);
      for (const toxic of toxicsFor(profile)) await api("POST", "/proxies/minecraft/toxics", toxic);
    },
    stop,
  };
}
