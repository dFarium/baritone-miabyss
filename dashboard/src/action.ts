import { ref } from 'vue';

/** Una orden en curso no se puede lanzar otra vez, y su error queda a la vista. */
export function useAction() {
  const busy = ref(false);
  const error = ref('');
  async function run(work: () => Promise<unknown>): Promise<boolean> {
    if (busy.value) return false;
    busy.value = true;
    error.value = '';
    try {
      await work();
      return true;
    } catch (failure) {
      error.value = failure instanceof Error ? failure.message : String(failure);
      return false;
    } finally {
      busy.value = false;
    }
  }
  return { busy, error, run };
}
