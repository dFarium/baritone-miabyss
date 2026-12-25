<script setup lang="ts">
import { computed, reactive } from 'vue';
import { useAction } from '../action';
import { api } from '../api';
import { whole } from '../format';
import type { Config } from '../types';

const props = defineProps<{ config: Config }>();
const projectId = computed(() => props.config.projectId);

const settings = [
  { key: 'activeWorkers', label: 'Workers activos', hint: 'Si sobran, terminan su sector y esperan.', min: 1, max: undefined, step: 1 },
  { key: 'maxBlocksPerSecond', label: 'Cadencia máxima', hint: 'Bloques por segundo y worker, hasta 20.', min: 0.1, max: 20, step: 'any' },
  { key: 'stoneQuota', label: 'Cuota de stone', hint: 'Con Toque de seda; se llena primero.', min: 1, max: undefined, step: 1 },
  { key: 'cobbleQuota', label: 'Cuota de cobblestone', hint: 'Con las dos llenas se avisa.', min: 1, max: undefined, step: 1 },
] as const;
type Key = (typeof settings)[number]['key'];

// Solo se guarda lo que se está escribiendo; el resto muestra lo que confirma el orquestador.
const draft = reactive<Partial<Record<Key, number | ''>>>({});
const changes = computed(() =>
  Object.fromEntries(Object.entries(draft).filter(([key, value]) => value !== '' && value !== props.config[key as Key])),
);
const { busy, error, run } = useAction();

async function apply() {
  if (await run(() => api('PUT', `/projects/${projectId.value}/config`, changes.value))) discard();
}
function discard() {
  for (const key of Object.keys(draft) as Key[]) delete draft[key];
}
function edit(key: Key, event: Event) {
  const input = event.target as HTMLInputElement;
  draft[key] = input.value === '' ? '' : input.valueAsNumber;
}
</script>

<template>
  <section class="card settings" aria-labelledby="settings-title">
    <h2 id="settings-title">Ajustes en marcha</h2>
    <form @submit.prevent="apply">
      <label v-for="setting in settings" :key="setting.key">
        <span>{{ setting.label }}</span>
        <input
          type="number"
          :name="setting.key"
          :min="setting.min"
          :max="setting.max"
          :step="setting.step"
          :value="draft[setting.key] ?? config[setting.key]"
          @input="edit(setting.key, $event)"
        />
        <small class="muted">Ahora: {{ whole(config[setting.key]) }}. {{ setting.hint }}</small>
      </label>
      <div class="actions">
        <button class="primary" :disabled="busy || !Object.keys(changes).length">Aplicar</button>
        <button type="button" :disabled="busy || !Object.keys(draft).length" @click="discard">Descartar</button>
      </div>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <p class="muted">Revisión {{ config.revision }}</p>
    </form>
  </section>
</template>
