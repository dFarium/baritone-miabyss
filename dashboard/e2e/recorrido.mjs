// Recorrido del dashboard en Edge sin ventana, contra un orquestador, un PostgreSQL temporal y el simulador propios.
// Antes: compilar la solución .NET y `npm run build`. Uso: npm run recorrido -- [carpeta de capturas]
import { spawn, spawnSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright-core';

const root = resolve(fileURLToPath(import.meta.url), '../../..');
const shots = resolve(process.argv[2] ?? join(tmpdir(), 'dashboard-capturas'));
const pgBin = process.env.ORCHESTRATOR_TEST_PGBIN ?? 'C:\\Program Files\\PostgreSQL\\19\\bin';
const edge = process.env.EDGE_PATH ?? 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
const orchestratorDll = join(root, 'orchestrator/src/Orchestrator/bin/Debug/net10.0/Orchestrator.dll');
const simulatorDll = join(root, 'orchestrator/tools/Simulator/bin/Debug/net10.0/Simulator.dll');
mkdirSync(shots, { recursive: true });

const freePort = () =>
  new Promise((done) => {
    const server = createServer().listen(0, '127.0.0.1', () => {
      const { port } = server.address();
      server.close(() => done(port));
    });
  });

const work = mkdtempSync(join(tmpdir(), 'dash-pg-'));
const data = join(work, 'data');
let orchestrator, simulator, browser, database = false;
const started = Date.now();
const log = (text) => console.log(`[${((Date.now() - started) / 1000).toFixed(1).padStart(5)} s] ${text}`);

function pg(program, args) {
  const result = spawnSync(join(pgBin, program), args, { stdio: 'ignore', timeout: 60_000 });
  if (result.status !== 0) throw new Error(`${program} falló (${result.status})`);
}

async function cleanup() {
  await browser?.close().catch(() => {});
  simulator?.kill();
  orchestrator?.kill();
  if (database) spawnSync(join(pgBin, 'pg_ctl'), ['stop', '-D', data, '-m', 'immediate', '-w'], { stdio: 'ignore' });
  database = false;
  for (let i = 0; i < 20; i++) {
    try {
      rmSync(work, { recursive: true, force: true });
      return;
    } catch {
      await new Promise((r) => setTimeout(r, 200));
    }
  }
}

const watchdog = setTimeout(async () => {
  console.error('El recorrido tardó demasiado.');
  await cleanup();
  process.exit(1);
}, 200_000);

function check(condition, what) {
  if (!condition) throw new Error(`No se cumple: ${what}`);
  log(`✓ ${what}`);
}

try {
  const password = randomBytes(16).toString('hex');
  writeFileSync(join(work, 'pw'), password);
  pg('initdb', ['-D', data, '-U', 'postgres', '-A', 'scram-sha-256', `--pwfile=${join(work, 'pw')}`, '-E', 'UTF8', '--locale=C', '--no-sync']);
  rmSync(join(work, 'pw'));
  const pgPort = await freePort();
  database = true;
  pg('pg_ctl', ['start', '-D', data, '-w', '-l', join(work, 'server.log'), '-o', `-p ${pgPort} -h 127.0.0.1`]);

  const port = await freePort();
  const url = `http://127.0.0.1:${port}`;
  const startOrchestrator = async () => {
    orchestrator = spawn('dotnet', [orchestratorDll], {
      stdio: 'ignore',
      env: {
        ...process.env,
        ORCHESTRATOR_PORT: String(port),
        ORCHESTRATOR_DB: `Host=127.0.0.1;Port=${pgPort};Database=postgres;Username=postgres;Password=${password}`,
      },
    });
    for (let i = 0; i < 150; i++) {
      if (await fetch(`${url}/projects`).then((r) => r.ok, () => false)) return;
      await new Promise((r) => setTimeout(r, 100));
    }
    throw new Error('el orquestador no arrancó');
  };
  await startOrchestrator();
  log('servicios en marcha');

  browser = await chromium.launch({ executablePath: edge, headless: true });
  const page = await browser.newPage({ viewport: { width: 1280, height: 800 }, colorScheme: 'light', locale: 'es-ES' });
  page.setDefaultTimeout(30_000);
  const errors = [];
  let expected = null; // motivo por el que ahora se esperan errores de red del navegador
  const ignored = [];
  page.on('console', (m) => m.type() === 'error' && (expected ? ignored : errors).push(`${expected ?? ''} ${m.text()}`));
  page.on('pageerror', (e) => errors.push(e.message));

  const status = page.getByTestId('project-status');
  const button = (name) => page.getByRole('button', { name, exact: true });
  const sectors = (state) => page.locator(`.grid .sector[data-status="${state}"]`);
  const rows = (connected) => page.locator(`.workers tbody tr[data-connected="${connected}"]`);
  const until = async (what, condition) => {
    const limit = Date.now() + 30_000;
    while (!(await condition())) {
      if (Date.now() > limit) throw new Error(`Se agotó la espera: ${what}`);
      await page.waitForTimeout(100);
    }
    log(`✓ ${what}`);
  };
  const shot = (name, fullPage = true) => page.screenshot({ path: join(shots, `${name}.png`), fullPage });
  const fits = () => page.evaluate(() => document.scrollingElement.scrollWidth <= window.innerWidth);

  await page.goto(url);
  await page.getByText('En vivo').waitFor();

  // Crear
  await page.locator('input[name="name"]').fill('Piso de prueba');
  await page.locator('input[name="max-x"]').fill('95');
  await page.locator('input[name="max-y"]').fill('19');
  await page.locator('input[name="max-z"]').fill('95');
  // El simulador entrega la mitad de cada piedra: con la mitad de cuota el aviso llega a tiempo.
  await page.locator('input[name="stoneQuota"]').fill('17280');
  await page.locator('input[name="cobbleQuota"]').fill('17280');
  await shot('0-crear', false);
  await button('Crear proyecto').click();
  await until('proyecto creado, sin iniciar', async () => (await status.textContent().catch(() => ''))?.includes('Sin iniciar'));

  simulator = spawn('dotnet', [simulatorDll, `--puerto=${port}`, '--velocidad=16', '--repasos-con-bloques=1'], {
    stdio: ['pipe', 'ignore', 'inherit'],
  });
  const tell = (line) => simulator.stdin.write(line + '\n');
  await until('8 workers conectados', async () => (await rows(true).count()) === 8);
  const sim1 = page.locator('.workers tbody tr', { hasText: /sim-\w+-1\b/ });
  await until('cada worker muestra cómo está', async () => (await page.locator('.workers .player').count()) === 8);
  check(
    (await sim1.locator('[data-item="health"]').textContent()).includes('6/20') &&
      (await sim1.locator('.player .bad', { hasText: 'bajo' }).count()) === 3,
    'vida, hambre y pico bajos se marcan con texto además del color',
  );
  check((await sim1.locator('[data-item="packs"]').count()) === 0, 'sin mochilas no se muestra el dato');

  // Iniciar
  await button('Iniciar').click();
  await until('en marcha con 8 sectores excavándose', async () => (await sectors('mining').count()) === 8);
  await until('el ritmo y el tiempo restante aparecen', () => page.getByTestId('remaining').isVisible());
  await until('aviso de sector que se rehace', () => page.locator('.alerts li[data-kind="rework"]').count().then((n) => n > 0));
  await until('aviso de cuota llena', async () => {
    const all = page.getByRole('button', { name: /Ver los \d+/ });
    if (await all.isVisible()) await all.click();
    return (await page.locator('.alerts li[data-kind="quota_reached"]').count()) > 0;
  });
  const less = button('Ver solo los últimos');
  if (await less.isVisible()) await less.click();

  // De 8 a 3
  await page.locator('input[name="activeWorkers"]').fill('3');
  await button('Aplicar').click();
  await until('el orquestador confirma 3 workers activos', () => page.getByText('Ahora: 3.').isVisible());
  const busyWorkers = () => page.locator('.workers tbody tr', { hasText: /(Excavar|Repasar) \d/ }).count();
  await until('solo 3 workers con sector', async () => (await busyWorkers()) === 3);
  await page.locator('select').focus();
  await page.keyboard.press('Tab');
  check(
    await page.evaluate(() => document.activeElement.classList.contains('sector') && getComputedStyle(document.activeElement).outlineStyle === 'solid'),
    'con el teclado se llega a los sectores y el foco se ve',
  );
  check(await fits(), 'a 1280 px no hay desplazamiento horizontal');
  await shot('1-escritorio-claro');
  await page.emulateMedia({ colorScheme: 'dark' });
  await shot('2-escritorio-oscuro');
  await page.setViewportSize({ width: 390, height: 844 });
  check(await fits(), 'en móvil no hay desplazamiento horizontal');
  await shot('3-movil-oscuro');
  await page.emulateMedia({ colorScheme: 'light' });
  await shot('4-movil-claro');
  await page.setViewportSize({ width: 1280, height: 800 });

  // Pausar (con la petición lenta, un doble clic manda una sola orden) y reanudar
  let pauses = 0;
  await page.route('**/pause', async (route) => {
    pauses++;
    await new Promise((r) => setTimeout(r, 600));
    await route.continue();
  });
  await button('Pausar').dblclick();
  await until('en pausa', async () => (await status.textContent()).includes('En pausa'));
  check(pauses === 1, 'el doble clic envió una sola orden');
  check(!(await page.getByTestId('remaining').isVisible()), 'en pausa no se estima el tiempo restante');
  await button('Reanudar').click();
  await until('en marcha otra vez', async () => (await status.textContent()).includes('En marcha'));

  // Errores de la API en palabras, y token de un solo vistazo
  await page.locator('input[name="worker"]').fill('manual');
  await button('Dar de alta').click();
  const token = await page.getByTestId('token').textContent();
  check(/^[0-9A-F]{64}$/.test(token), 'se muestra el token del worker nuevo');
  const workerFile = JSON.parse(await page.getByTestId('worker-file').textContent());
  check(workerFile.token === token && workerFile.orchestrator === `127.0.0.1:${port}`, 'worker.json listo para copiar, con la dirección de la página');
  await button('Ya lo guardé').click();
  check(
    await page.evaluate((t) => !document.body.innerHTML.includes(t) && localStorage.length + sessionStorage.length === 0, token),
    'el token no queda en la página ni guardado',
  );
  expected = 'nombre repetido:';
  await page.locator('input[name="worker"]').fill('manual');
  await button('Dar de alta').click();
  await until('el error se explica en palabras', () => page.getByText('ya existe un worker con ese nombre').isVisible());
  await page.waitForTimeout(200);
  expected = null;

  // Muerte y reactivación: el worker dado de alta a mano avisa de que murió
  const socket = new WebSocket(`ws://127.0.0.1:${port}/ws/worker`, { headers: { Authorization: `Bearer ${token}` } });
  await new Promise((done, fail) => Object.assign(socket, { onopen: done, onerror: fail }));
  const say = (seq, type, body) => socket.send(JSON.stringify({ v: 1, id: `muerte-${seq}`, seq, type, body }));
  say(1, 'WorkerRegistered', { clientVersion: 'recorrido' });
  say(2, 'WorkerStopped', { reason: 'dead' });
  const manual = page.locator('.workers tbody tr', { hasText: 'manual' });
  await until('el worker muerto se ve como tal', async () => (await manual.textContent()).includes('Muerto'));
  await until('aviso de muerte', () => page.locator('.alerts', { hasText: 'manual murió' }).isVisible());
  say(3, 'Heartbeat', { status: { position: { x: 1, y: 2, z: 3 }, health: 4, food: 2, freeSlots: 0, pickDurability: 3 } });
  say(4, 'WorkerStateChanged', { state: 'WAITING_FOR_OPERATOR', alert: 'storage_full' });
  await until('el estado del worker manual llega', () => manual.locator('.player').isVisible());
  await until('aviso de depósito lleno, en palabras', () => page.locator('.alerts li[data-kind="storage_full"]').isVisible());
  await shot('5-muerto', false);
  await button('Reactivar manual').click();
  await until('reactivado, sin el botón', async () => (await button('Reactivar manual').count()) === 0);
  socket.close();
  await until('vuelve a figurar desconectado', async () => (await manual.getAttribute('data-connected')) === 'false');
  check((await manual.locator('.player').count()) === 0, 'al desconectarse no se muestran datos viejos');

  // Desconectar uno
  const before = await rows(true).count();
  tell('desconectar 2');
  await until('un worker figura desconectado', async () => (await rows(true).count()) === before - 1);
  await until('aviso de desconexión', () => page.locator('.alerts', { hasText: 'se desconectó' }).isVisible());

  // Reiniciar el orquestador
  expected = 'orquestador caído:';
  orchestrator.kill();
  await until('aviso de conexión perdida', () => page.locator('.banner').isVisible());
  check(await page.locator('main.stale[inert]').count() === 1, 'los datos se marcan como viejos y no se puede actuar');
  await page.waitForTimeout(2500);
  await shot('5-conexion-perdida', false);
  await startOrchestrator();
  await until('vuelve a estar en vivo', () => page.getByText('En vivo').isVisible());
  expected = null;
  check(!(await page.locator('.banner').isVisible()), 'el aviso desaparece');
  await until('los workers vuelven', async () => (await rows(true).count()) === before - 1);

  // Detener, con confirmación
  await button('Detener…').click();
  await shot('6-confirmar-detener', false);
  await button('No, seguir').click();
  check((await status.textContent()).includes('En marcha'), 'cancelar no detiene');
  await button('Detener…').click();
  await button('Sí, detener').click();
  await until('detenido', async () => (await status.textContent()).includes('Detenido'));
  await until('nadie conserva sector', async () => (await busyWorkers()) === 0);

  // Crear desde la página un proyecto con depósito, servidor de destino y un acceso
  await button('Nuevo proyecto').click();
  const create = page.locator('.create');
  await create.locator('input[name="name"]').fill('Con depósito');
  for (const [axis, value] of [['x', '31'], ['y', '4'], ['z', '31']]) await create.locator(`input[name="max-${axis}"]`).fill(value);
  await create.locator('input[name="address"]').fill('Mina.Local:25566');
  await create.getByRole('button', { name: 'Añadir servidor' }).click();
  await until('servidor añadido a la lista, en minúsculas', () => create.locator('li[data-server="mina.local:25566"]').isVisible());
  await create.locator('select[name="server"]').selectOption('mina.local:25566');
  await create.getByText('Pegar varios de una categoría').click();
  await create.locator('textarea[name="paste"]').fill('1 0 40  1 0 41\n3 0 40');
  await create.getByRole('button', { name: 'Añadir líneas' }).click();
  await until('una línea mala se explica y no se añade nada', () => create.getByText('Línea 2: se esperan 6').isVisible());
  check((await create.getByTestId('site').count()) === 0, 'sin filas tras el error');
  await create.locator('textarea[name="paste"]').fill('1 0 40  1 0 41\n3 0 40  3 0 41');
  await create.getByRole('button', { name: 'Añadir líneas' }).click();
  check((await create.getByTestId('site').count()) === 2, 'dos líneas pegadas, dos cofres');
  await create.getByRole('button', { name: 'Añadir sitio' }).click();
  await create.locator('select[name="site-2-category"]').selectOption('safe');
  check((await create.locator('input[name^="site-2-chest"]').count()) === 0, 'del cuarto seguro solo se pide dónde pararse');
  await create.getByRole('button', { name: 'Crear proyecto' }).click();
  await until('las coordenadas que faltan se explican', () => create.getByText('Faltan coordenadas en el sitio 3').isVisible());
  check((await create.locator('input[name="name"]').inputValue()) === 'Con depósito', 'tras el fallo se conserva lo escrito');
  for (const [axis, value] of [['x', '7'], ['y', '0'], ['z', '41']]) await create.locator(`input[name="site-2-stand-${axis}"]`).fill(value);
  await create.getByRole('button', { name: 'Añadir acceso' }).click();
  for (const corner of ['min', 'max'])
    for (const [axis, value] of [['x', '2'], ['y', '0'], ['z', '-1']]) await create.locator(`input[name="access-0-${corner}-${axis}"]`).fill(value);
  await shot('7-crear-con-deposito');
  await create.getByRole('button', { name: 'Crear proyecto' }).click();
  const logistics = page.locator('.logistics');
  await until('los sitios aparecen por categoría', async () => (await logistics.locator('[data-category]').count()) === 2);
  const listed = await logistics.textContent();
  check(
    ['Cofres de piedra', '1, 0, 40', '3, 0, 40', 'Cuarto seguro', '7, 0, 41'].every((t) => listed.includes(t)),
    'con nombres y coordenadas; del cuarto, dónde pararse',
  );

  // Pausar y corregir un cofre
  await button('Iniciar').click();
  await until('en marcha', async () => (await status.textContent()).includes('En marcha'));
  const panel = page.locator('.sites-panel');
  check((await panel.count()) === 0, 'en marcha no se ofrece corregir');
  await button('Pausar').click();
  await until('en pausa se puede corregir', () => panel.isVisible());
  await panel.locator('input[name="site-0-chest-x"]').fill('9');
  await page.waitForTimeout(2500);
  check((await panel.locator('input[name="site-0-chest-x"]').inputValue()) === '9', 'los envíos en vivo no pisan lo que se edita');
  await panel.locator('input[name="address"]').fill('otro.local');
  await panel.getByRole('button', { name: 'Añadir servidor' }).click();
  await until('segundo servidor añadido', () => panel.locator('li[data-server="otro.local"]').isVisible());
  await panel.getByRole('button', { name: 'Quitar otro.local' }).click();
  await until('y quitado', async () => (await panel.locator('li[data-server="otro.local"]').count()) === 0);
  expected = 'servidor en uso:';
  await panel.getByRole('button', { name: 'Quitar mina.local:25566' }).click();
  await until('no se quita el que está en uso, y se explica', () => panel.getByText('lo usa un proyecto sin terminar').isVisible());
  await page.waitForTimeout(200);
  expected = null;
  await panel.getByRole('button', { name: 'Guardar cambios' }).click();
  await until('el cofre corregido llega a la logística', async () => (await logistics.textContent()).includes('9, 0, 40'));
  await until('sin cambios pendientes', () => panel.getByRole('button', { name: 'Guardar cambios' }).isDisabled());
  await shot('8-corregir');
  await page.setViewportSize({ width: 390, height: 844 });
  check(await fits(), 'en móvil el formulario no desborda');
  await shot('9-corregir-movil');
  await page.setViewportSize({ width: 1280, height: 800 });

  log(`errores de red esperados e ignorados: ${ignored.length}`);
  ignored.slice(0, 3).forEach((e) => log(`  ${e.slice(0, 160)}`));
  check(errors.length === 0, `sin errores en la consola ${errors.join(' | ')}`);
  log(`capturas en ${shots}`);
} catch (failure) {
  console.error(failure.message);
  await browser?.contexts()[0]?.pages()[0]?.screenshot({ path: join(shots, 'fallo.png'), fullPage: true }).catch(() => {});
  process.exitCode = 1;
} finally {
  clearTimeout(watchdog);
  await cleanup();
}
