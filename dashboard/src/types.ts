// Lo que envía el orquestador (DashboardModels.cs). Un campo ausente o nulo significa que no se sabe.

export type ProjectStatus = 'created' | 'running' | 'paused' | 'stopped' | 'completed';
export type SectorStatus = 'pending' | 'mining' | 'mined' | 'verifying' | 'verified';

export interface SectorRef {
  ix: number;
  iz: number;
}

export interface Sector extends SectorRef {
  status: SectorStatus;
  reworkCount: number;
  blocksCleared: number;
  workerId?: number | null;
}

export interface Layer {
  number: number;
  minY: number;
  maxY: number;
  status: 'locked' | 'mining' | 'verifying' | 'verified';
  totalSectors: number;
  verifiedSectors: number;
  sectors: Sector[];
}

export interface Position {
  x: number;
  y: number;
  z: number;
}

export type SiteCategory = 'stone' | 'valuables' | 'potions' | 'food' | 'tools' | 'lava' | 'crafting' | 'safe';

/** Cómo está el jugador según su último latido; lo que no se sabe no llega. */
export interface WorkerStatus {
  position: Position;
  health: number;
  food: number;
  freeSlots: number;
  hasteSeconds?: number | null;
  pickDurability?: number | null;
  potions?: number | null;
  foodItems?: number | null;
  packFreeSlots?: number | null;
}

export interface Config {
  projectId: number;
  revision: number;
  activeWorkers: number;
  maxBlocksPerSecond: number;
  stoneQuota: number;
  stoneDeposited: number;
  stoneReached: boolean;
  cobbleQuota: number;
  cobbleDeposited: number;
  cobbleReached: boolean;
  quotaReached: boolean;
  box: { min: Position; max: Position };
  sectorSize: number;
  storage: { category: SiteCategory; chest: Position; stand: Position }[];
  openings: { min: Position; max: Position }[];
  server?: string | null;
}

export interface Project {
  id: number;
  name: string;
  status: ProjectStatus;
  config: Config;
  layers: Layer[];
  progress: {
    clearedBlocks: number;
    totalBlocks: number;
    openLayer?: number | null;
    blocksPerSecond?: number | null;
    remainingSeconds?: number | null;
  };
}

export interface Worker {
  id: number;
  name: string;
  connected: boolean;
  state?: string | null;
  lastSeenAt?: string | null;
  task?: 'mine' | 'verify' | null;
  layer?: number | null;
  sector?: SectorRef | null;
  blocks?: number | null;
  sectorBlocks?: number | null;
  /** Murió y no recibe trabajo hasta que se le reactive. */
  dead: boolean;
  /** Solo con el worker conectado. */
  status?: WorkerStatus | null;
}

export interface Alert {
  kind: 'quota_reached' | 'rework' | 'repeated_rework' | 'lease_expired' | 'worker_disconnected' | 'WAITING_FOR_OPERATOR'
    | 'worker_dead' | 'threat_persists' | 'dead_stranded' | 'no_potions' | 'no_food' | 'no_pick' | 'storage_full' | 'wrong_server';
  workerId?: number | null;
  layer?: number | null;
  sector?: SectorRef | null;
  at: string;
}

export interface State {
  serverTime: string;
  project?: Project | null;
  workers: Worker[];
  alerts: Alert[];
}
