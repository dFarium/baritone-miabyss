const fields: Record<string, string> = {
  name: 'Nombre',
  box: 'Área',
  layerHeight: 'Alto de piso',
  sectorSize: 'Lado de sector',
  activeWorkers: 'Workers activos',
  maxBlocksPerSecond: 'Cadencia',
  stoneQuota: 'Cuota de stone',
  cobbleQuota: 'Cuota de cobblestone',
  storage: 'Depósitos',
  openings: 'Accesos',
  ramp: 'Rampa',
  server: 'Servidor',
  address: 'Servidor',
};

export class ApiError extends Error {}

/** Las órdenes van por la API REST; el resultado se ve cuando el orquestador lo confirma por el hub. */
export async function api<T>(method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, body?: unknown): Promise<T> {
  let response: Response;
  try {
    response = await fetch(path, {
      method,
      headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(10_000),
    });
  } catch {
    throw new ApiError('No hubo respuesta del orquestador. Comprueba el estado antes de repetir.');
  }
  if (response.ok) return (await response.json()) as T;

  const errors: string[] = await response.json().then(
    (data) => data.errors ?? [],
    () => [],
  );
  const words = errors.map((error) => error.replace(/^(\w+)(?:\.\w+)?:/, (all, field) => (fields[field] ? `${fields[field]}:` : all)));
  throw new ApiError(words.join(' · ') || `El orquestador respondió con un error (${response.status}).`);
}
