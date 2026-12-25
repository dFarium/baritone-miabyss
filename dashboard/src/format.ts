import type { Alert, SectorRef } from './types';

const integers = new Intl.NumberFormat('es-ES', { maximumFractionDigits: 0, useGrouping: true });
const decimals = new Intl.NumberFormat('es-ES', { maximumFractionDigits: 1 });
const clock = new Intl.DateTimeFormat('es-ES', { hour: '2-digit', minute: '2-digit', second: '2-digit' });

export const NO_DATA = 'sin datos';
export const whole = (value: number) => integers.format(value);
export const decimal = (value: number) => (value >= 100 ? integers : decimals).format(value);
export const time = (iso: string) => clock.format(new Date(iso));
export const sectorName = (sector: SectorRef) => `${sector.ix},${sector.iz}`;
/** El piso −1 es la excavación de la rampa al fondo, que se reparte antes del primero. */
export const layerName = (number: number) => (number < 0 ? 'rampa' : `piso ${number + 1}`);

export function duration(seconds: number): string {
  const s = Math.max(0, Math.round(seconds));
  if (s < 60) return `${s} s`;
  if (s < 3600) return `${Math.floor(s / 60)} min ${s % 60} s`;
  return `${Math.floor(s / 3600)} h ${Math.floor((s % 3600) / 60)} min`;
}

export const projectStatus = {
  created: 'Sin iniciar',
  running: 'En marcha',
  paused: 'En pausa',
  stopped: 'Detenido',
  completed: 'Terminado',
} as const;

export const layerStatus = {
  locked: 'sin abrir',
  mining: 'excavando',
  verifying: 'en repaso',
  verified: 'terminado',
} as const;

export const sectorStatus = {
  pending: 'Pendiente',
  mining: 'Excavando',
  mined: 'Por repasar',
  verifying: 'Repasando',
  verified: 'Verificado',
} as const;

const workerStates: Record<string, string> = {
  IDLE: 'Parado',
  WAITING_FOR_ASSIGNMENT: 'Esperando sector',
  NAVIGATING: 'Desplazándose',
  MINING: 'Trabajando',
  COLLECTING_ORES: 'Recogiendo',
  REPAIRING: 'Reparando',
  DEPOSITING: 'Depositando',
  RESTOCKING: 'Reabasteciendo',
  CONSUMING_POTION: 'Tomando poción',
  EATING: 'Comiendo',
  RETREATING: 'Retirándose',
  WAITING_FOR_SAFETY: 'Esperando que sea seguro',
  STORAGE_SATURATED: 'Depósito lleno',
  DEAD: 'Muerto',
  WAITING_FOR_OPERATOR: 'Te está esperando',
  PAUSED: 'En pausa',
  DISCONNECTED: 'Desconectado',
  ERROR: 'Error',
};
export const workerState = (state?: string | null) => (state ? (workerStates[state] ?? state) : NO_DATA);

export function alertText(alert: Alert, workerName: (id: number) => string): string {
  const who = alert.workerId ? workerName(alert.workerId) : 'un worker';
  const ramp = (alert.layer ?? 0) < 0;
  const where = !alert.sector
    ? 'un sector'
    : ramp
      ? 'tramo de la rampa'
      : `sector ${sectorName(alert.sector)} del piso ${(alert.layer ?? 0) + 1}`;
  switch (alert.kind) {
    case 'quota_reached':
      return 'Cuotas de stone y cobblestone llenas';
    case 'rework':
      return `El ${where} se rehace: el repaso encontró bloques`;
    case 'repeated_rework':
      return `El ${where} ya ha fallado varios repasos seguidos`;
    case 'lease_expired':
      return `Plazo vencido de ${who}: el ${where} vuelve a repartirse`;
    case 'worker_disconnected':
      return `${who} se desconectó`;
    case 'WAITING_FOR_OPERATOR':
      return `${who}: depósito lleno o esperando ayuda`;
    case 'worker_dead':
      return `${who} murió: queda detenido hasta que lo reactives`;
    case 'threat_persists':
      return `${who}: lleva más de 5 minutos retirado`;
    case 'dead_stranded':
      return `${who} no puede llegar al cuarto seguro tras morir`;
  }
}
