import { ref } from 'vue';
import { useAction } from './action';
import { api } from './api';

/** La lista de servidores permitidos; la comparten el formulario de crear y el de corregir. */
export function useServers() {
  const servers = ref<string[]>([]);
  const { busy, error, run } = useAction();
  const load = async (work: () => Promise<string[]>) => run(async () => (servers.value = await work()));
  void load(() => api('GET', '/servers'));
  return {
    servers,
    busy,
    error,
    add: (address: string) => load(() => api('POST', '/servers', { address })),
    remove: (address: string) => load(() => api('DELETE', `/servers/${encodeURIComponent(address)}`)),
  };
}
