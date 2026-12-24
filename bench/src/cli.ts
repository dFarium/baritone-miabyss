import { flag, HOST, MINECRAFT_VERSION, PORTS } from "./config.ts";
import { giveKit } from "./kit.ts";
import { PROFILES, startNetwork, type NetworkSimulator, type ProfileName } from "./network.ts";
import { measureRtt } from "./rtt.ts";
import { startServer, type BenchServer } from "./server.ts";
import { fill, matchesReference, prepareTerrain, prepareWorld, saveReference, TERRAINS } from "./terrain.ts";
import { parseVariant, VARIANTS, type Variant } from "./variants.ts";

interface Environment { readonly server: BenchServer; readonly network: NetworkSimulator; stop(): Promise<void> }

async function start(variant: Variant = VARIANTS.paper): Promise<Environment> {
  const started = await Promise.allSettled([startServer(variant), startNetwork()]);
  const [server, network] = started;
  if (server.status === "fulfilled" && network.status === "fulfilled") {
    return {
      server: server.value, network: network.value,
      async stop() { await Promise.all([server.value.stop(), network.value.stop()]); },
    };
  }
  await Promise.all(started.map((r) => r.status === "fulfilled" ? r.value.stop() : undefined));
  throw server.status === "rejected" ? server.reason : (network as PromiseRejectedResult).reason;
}

async function up(profileName: string, variant: Variant): Promise<void> {
  if (!(profileName in PROFILES)) {
    throw new Error(`Perfil desconocido "${profileName}". Opciones: ${Object.keys(PROFILES).join(", ")}`);
  }
  const env = await start(variant);
  try {
    await prepareWorld(env.server.rcon);
    for (const terrain of Object.values(TERRAINS)) await prepareTerrain(env.server.rcon, terrain);
    await env.network.apply(PROFILES[profileName as ProfileName]);
    const { median } = await measureRtt(PORTS.client);
    console.log(`Listo: Minecraft ${MINECRAFT_VERSION} en ${HOST}:${PORTS.client}, RTT medido ${median.toFixed(1)} ms.`);
    console.log("Ctrl+C para detener.");
    process.off("SIGINT", abort);
    await new Promise<void>((resolve) => process.once("SIGINT", resolve));
    console.log("Deteniendo...");
  } finally {
    await env.stop();
  }
}

/** Comprueba los criterios de salida de la parte 2. */
async function verify(): Promise<boolean> {
  const checks: { name: string; ok: boolean; detail: string }[] = [];
  const check = (name: string, ok: boolean, detail: string) => {
    checks.push({ name, ok, detail });
    console.log(`${ok ? "OK   " : "FALLA"} ${name}: ${detail}`);
  };
  const env = await start();
  try {
    const { rcon } = env.server;
    await prepareWorld(rcon);
    for (const terrain of Object.values(TERRAINS)) {
      const { box } = terrain;
      await prepareTerrain(rcon, terrain);
      await saveReference(rcon, box);
      // Daño deliberado: la comparación debe detectarlo y la segunda preparación, repararlo.
      await fill(rcon, { min: box.min, max: { ...box.max, x: box.min.x + 4 } }, "minecraft:air");
      const detected = !await matchesReference(rcon, box);
      const begin = performance.now();
      await prepareTerrain(rcon, terrain);
      const elapsed = Math.round(performance.now() - begin);
      const same = await matchesReference(rcon, box);
      check(`terreno ${terrain.name}`, detected && same,
        `daño ${detected ? "detectado" : "NO detectado"}, segunda preparación ${same ? "idéntica" : "DISTINTA"} (${elapsed} ms)`);
    }
    for (const [name, profile] of Object.entries(PROFILES)) {
      await env.network.apply(profile);
      const rtt = await measureRtt(PORTS.client, profile.jitter > 0 ? 600 : 60);
      const ok = Math.abs(rtt.median - profile.rtt) <= 5;
      check(`red ${name}`, ok,
        `mediana ${rtt.median.toFixed(1)} ms, p5 ${rtt.p5.toFixed(1)}, p95 ${rtt.p95.toFixed(1)} (n=${rtt.samples})`);
    }
  } finally {
    await env.stop();
  }
  return checks.every((c) => c.ok);
}

/** Hasta que el entorno esté listo, Ctrl+C sale de inmediato; "exit" termina los procesos hijos. */
const abort = () => process.exit(130);
process.once("SIGINT", abort);

const [command, argument] = process.argv.slice(2).filter((a) => !a.startsWith("--"));
try {
  if (command === "up") await up(argument ?? "245", parseVariant(flag("variante") ?? "paper"));
  else if (command === "verify") process.exitCode = await verify() ? 0 : 1;
  else if (command === "kit") await giveKit();
  else { console.error("Uso: npm run up [-- perfil --variante=<id>] | npm run kit | npm run verify"); process.exitCode = 2; }
} catch (error) {
  console.error(error);
  process.exitCode = 1;
}
