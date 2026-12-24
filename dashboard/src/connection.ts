import { HubConnectionBuilder, LogLevel } from '@microsoft/signalr';
import { onMounted, onUnmounted, reactive } from 'vue';
import type { State } from './types';

export interface Live {
  state: State | null;
  /** Falso mientras no se sepa que lo mostrado es actual. */
  current: boolean;
  problem: '' | 'connection' | 'database';
  receivedAt: number;
  now: number;
}

const RETRY_MS = 2000;

export function useLive(): Live {
  const live = reactive<Live>({ state: null, current: false, problem: '', receivedAt: 0, now: Date.now() });

  const connection = new HubConnectionBuilder()
    .withUrl('/hub/dashboard')
    .withAutomaticReconnect({ nextRetryDelayInMilliseconds: () => RETRY_MS })
    .configureLogging(LogLevel.None)
    .build();
  // Un servidor colgado no cierra la conexión: se da por perdida al rato de no oírlo.
  connection.serverTimeoutInMilliseconds = 10_000;
  connection.keepAliveIntervalInMilliseconds = 3000;

  let closed = false;
  const lost = () => {
    live.current = false;
    live.problem = 'connection';
  };

  connection.on('state', (state: State) => {
    live.state = state;
    live.receivedAt = Date.now();
    live.current = true;
    live.problem = '';
  });
  connection.on('unavailable', () => {
    live.current = false;
    live.problem = 'database';
  });
  connection.onreconnecting(lost);
  connection.onclose(() => {
    lost();
    if (!closed) void start();
  });

  async function start() {
    while (!closed) {
      try {
        await connection.start();
        return;
      } catch {
        lost();
        await new Promise((resolve) => setTimeout(resolve, RETRY_MS));
      }
    }
  }

  let timer = 0;
  onMounted(() => {
    void start();
    timer = window.setInterval(() => (live.now = Date.now()), 1000);
  });
  onUnmounted(() => {
    closed = true;
    window.clearInterval(timer);
    void connection.stop();
  });
  return live;
}
