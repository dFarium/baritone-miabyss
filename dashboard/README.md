# Dashboard

Panel web del [orquestador](../orchestrator/README.md). Diseño: [docs/13-dashboard.md](../docs/13-dashboard.md). Vue 3, TypeScript, Vite y SignalR.

```powershell
npm ci
npm run check    # tipos
npm run build    # deja dist/, que sirve el orquestador en http://127.0.0.1:5280
```

**Desarrollo:** con el orquestador en marcha, `npm run dev` abre http://127.0.0.1:5173 y reenvía la API y el hub al puerto 5280 (o `ORCHESTRATOR_PORT`). El orquestador solo acepta su propio origen; el proxy traduce el de Vite y ningún otro.

**Recorrido en navegador:** usa el Edge instalado, sin ventana, y levanta un PostgreSQL temporal, el orquestador y el simulador. Dura alrededor de un minuto.

```powershell
dotnet build ../orchestrator/Orchestrator.slnx
npm run build
npm run recorrido -- C:\ruta\para\capturas   # sin ruta, en %TEMP%\dashboard-capturas
```

Otras rutas: `ORCHESTRATOR_TEST_PGBIN` (PostgreSQL) y `EDGE_PATH`.
