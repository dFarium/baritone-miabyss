<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { useAction } from '../action';
import { api } from '../api';
import { fromConfig, toRequest, type SitesDraft } from '../sites';
import type { Config } from '../types';
import SitesEditor from './SitesEditor.vue';

const props = defineProps<{ config: Config }>();

const draft = reactive(fromConfig(props.config));
/** Lo confirmado de lo que partió el borrador. */
const origin = ref(JSON.stringify(draft));
const dirty = computed(() => JSON.stringify(draft) !== origin.value);

function reset(next: SitesDraft) {
  origin.value = JSON.stringify(next);
  Object.assign(draft, next);
}
// Los envíos en vivo no pisan lo que se está editando.
watch(
  () => JSON.stringify(fromConfig(props.config)),
  (next) => {
    if (!dirty.value) reset(JSON.parse(next));
  },
);

const { busy, error, run } = useAction();
async function save() {
  await run(async () => {
    const request = toRequest(draft);
    const before = JSON.parse(origin.value) as SitesDraft;
    const edited = (key: keyof SitesDraft) => JSON.stringify(draft[key]) !== JSON.stringify(before[key]);
    const changes = Object.fromEntries(Object.entries(request).filter(([key]) => edited(key as keyof SitesDraft)));
    reset(fromConfig(await api<Config>('PUT', `/projects/${props.config.projectId}/config`, changes)));
  });
}
</script>

<template>
  <section class="card sites-panel" aria-labelledby="sites-title">
    <h2 id="sites-title">Corregir sitios, accesos y servidor</h2>
    <p class="muted">Solo sin iniciar o en pausa. El área y la rampa no se cambian.</p>
    <form novalidate @submit.prevent="save">
      <SitesEditor :draft="draft" />
      <div class="actions">
        <button class="primary" :disabled="busy || !dirty">Guardar cambios</button>
        <button type="button" :disabled="busy || !dirty" @click="reset(fromConfig(config))">Descartar</button>
      </div>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
    </form>
  </section>
</template>
