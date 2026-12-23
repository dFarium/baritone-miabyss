import { spawn } from "node:child_process";
import { readdir, readFile, rm } from "node:fs/promises";
import { join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { parseProbe, summarize } from "./analyze.ts";
import { BENCH_DIR, PORTS } from "./config.ts";
import { PICKAXE } from "./kit.ts";
import { PROFILES, startNetwork } from "./network.ts";
import { startServer } from "./server.ts";
import { prepareTerrain, prepareWorld, TERRAINS } from "./terrain.ts";

const PROBE_DIR = join(BENCH_DIR, "..", "mining-probe");
const LOGS = join(PROBE_DIR, "run", "mining-probe");

/** Un cliente real mina en un servidor local; se comprueba que el registro cuenta lo que pasó. */
await rm(LOGS, { recursive: true, force: true });
const server = await startServer();
const network = await startNetwork();
const { rcon } = server;
let failed = 0;
const check = (name: string, ok: boolean, detail: unknown) => {
  if (!ok) failed++;
  console.log(`${ok ? "OK   " : "FALLA"} ${name}: ${JSON.stringify(detail)}`);
};
try {
  await prepareWorld(rcon);
  await prepareTerrain(rcon, TERRAINS.piedra);
  await network.apply(PROFILES["245"]);
  const client = spawn("cmd", ["/c", ".\\gradlew.bat", "--console=plain", "selftestClient", `-PselftestPort=${PORTS.client}`],
    { cwd: PROBE_DIR, stdio: ["ignore", "pipe", "pipe"] });
  let output = "";
  client.stdout.on("data", (d: Buffer) => { output += d.toString(); });
  client.stderr.on("data", (d: Buffer) => { output += d.toString(); });
  const exit = new Promise<number | null>((resolve) => client.once("exit", resolve));

  let online = false;
  for (let i = 0; i < 240 && !online && client.exitCode === null; i++) {
    await sleep(500);
    online = /There are 1 /.test(await rcon.command("list"));
  }
  if (!online) throw new Error(`El cliente no entró:\n${output.slice(-4_000)}`);
  await sleep(2_000);
  const run = async (command: string) => {
    const reply = await rcon.command(command);
    if (/error|unknown|incorrect|<--\[HERE\]|No entity|No player/i.test(reply)) check(`comando ${command.slice(0, 40)}`, false, reply);
  };
  await run("tp @a 24.5 63 24.5");
  await run("effect give @a minecraft:haste 180 1");
  await run('summon minecraft:cow 27 63 24 {Tags:["probe"],CustomName:"Mob de prueba",NoAI:1b,Invulnerable:1b,Passengers:[{id:"minecraft:item_display",item:{id:"minecraft:paper",count:1,components:{"minecraft:item_model":"mineinabyss:prueba"}}}]}');
  // Igual que los mobs de ModelEngine: un soporte invisible con piezas y sin entidad real a la vista.
  await run('summon minecraft:area_effect_cloud 26 63 26 {Tags:["probe-model"],Duration:100000,Passengers:[{id:"minecraft:item_display",item:{id:"minecraft:bone",count:1,components:{"minecraft:item_model":"modelengine:prueba_mob/head"}}}]}');
  await run(`item replace entity @a weapon.mainhand with ${PICKAXE}`);
  // Mientras mina: el servidor restaura bloques ya rotos y coloca un mineral donde había piedra.
  await sleep(4_000);
  await run("fill 21 62 21 27 62 21 minecraft:stone");
  await run("fill 21 62 27 27 62 27 minecraft:coal_ore");
  // El empujón deja al jugador en el aire: va después de haber probado el mineral.
  await sleep(4_000);
  // En pacífico el daño de mobs es cero.
  await run("difficulty normal");
  await run("damage @a[limit=1] 1 minecraft:mob_attack by @e[tag=probe,limit=1]");
  await run("difficulty peaceful");
  await run("playsound minecraft:entity.zombie.ambient hostile @a 26 63 24");
  const code = await Promise.race([exit, sleep(60_000, "timeout" as const)]);
  check("el cliente cerró bien", code === 0, code);

  const [file] = await readdir(LOGS);
  const events = parseProbe(await readFile(join(LOGS, file!), "utf8"));
  const s = summarize(events);
  const latency = s.minado.confirmacionMs;
  const end = s.registro.cierre as { dropped?: number; failures?: number };
  check("servidor identificado", s.servidor.brand.includes("Paper") && s.servidor.paquetesConocidos.includes("minecraft:core@1.21.11"),
    [s.servidor.brand, s.servidor.paquetesConocidos]);
  check("TPS estimado", s.servidor.tps !== null && Math.abs(s.servidor.tps.median - 20) < 1, s.servidor.tps);
  const breaks = events.filter((e) => e.type === "action" && String(e.action).startsWith("START"));
  const speeds = (state: string) => breaks.filter((e) => e.state === state && e.onGround).map((e) => Number(e.progressPerTick));
  const [stone, ore] = [speeds("minecraft:stone"), speeds("minecraft:coal_ore")];
  check("piedra instantánea y mineral no", stone.length >= 40 && stone.every((p) => p >= 1) && ore.length > 0 && ore.every((p) => p < 1),
    { piedra: [stone.length, Math.min(...stone)], mineral: [ore.length, Math.max(...ore)], total: breaks.length });
  check("confirmación acorde a 245 ms", latency !== null && latency.median > 240 && latency.median < 320, latency);
  check("reaparición de piedra detectada", (s.minado.parpadeos["B-rechazada"]?.total ?? 0) > 0, s.minado.parpadeos["B-rechazada"]);
  check("mineral detectado", (s.minado.parpadeos["C-otro-bloque"]?.total ?? 0) > 0 && s.minado.mineralesRecibidos > 0, s.minado.mineralesRecibidos);
  const signatures = s.entidades.map((e) => e.signature);
  check("mob personalizado descrito", signatures.some((x) => x.includes("Mob de prueba")) && signatures.some((x) => x.includes("mineinabyss:prueba")), signatures);
  check("modelo agrupado y seguido", s.modelos.some((m) => m.modelo === "prueba_mob" && m.vistos === 1 && m.muestras > 5), s.modelos);
  check("golpe propio anotado", events.some((e) => e.type === "interactEntity"), "interactEntity");
  check("autor del daño", s.danos.some((d) => d.includes("Mob de prueba")), s.danos);
  check("sonidos de criaturas", s.sonidos.includes("minecraft:entity.zombie.ambient"), s.sonidos);
  check("jugadores excluidos", !events.some((e) => e.type === "entity" && (e.data as { entity: string }).entity === "minecraft:player"), "sin entidades player");
  check("sin pérdidas ni errores", end.dropped === 0 && end.failures === 0, end);
} finally {
  await Promise.all([server.stop(), network.stop()]);
}
process.exitCode = failed === 0 ? 0 : 1;
