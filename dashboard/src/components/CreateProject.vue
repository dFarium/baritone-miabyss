<script setup lang="ts">
import { reactive } from 'vue';
import { useAction } from '../action';
import { api } from '../api';

defineProps<{ cancellable: boolean; blocked: boolean }>();
const emit = defineEmits<{ done: [] }>();

const form = reactive({
  name: '',
  min: { x: 0, y: 0, z: 0 },
  max: { x: 127, y: 14, z: 127 },
  layerHeight: 5,
  sectorSize: 16,
  activeWorkers: 8,
  maxBlocksPerSecond: 20,
  stoneQuota: 34560,
  cobbleQuota: 34560,
});
const numbers = [
  { key: 'layerHeight', label: 'Alto de piso' },
  { key: 'sectorSize', label: 'Lado de sector' },
  { key: 'activeWorkers', label: 'Workers activos' },
  { key: 'maxBlocksPerSecond', label: 'Cadencia (bloques/s)' },
  { key: 'stoneQuota', label: 'Cuota de stone' },
  { key: 'cobbleQuota', label: 'Cuota de cobblestone' },
] as const;
const axes = ['x', 'y', 'z'] as const;
const { busy, error, run } = useAction();

async function create() {
  const { min, max, ...rest } = form;
  if (await run(() => api('POST', '/projects', { ...rest, box: { min, max } }))) emit('done');
}
</script>

<template>
  <section class="card create" aria-labelledby="create-title">
    <h2 id="create-title">Nuevo proyecto</h2>
    <p v-if="blocked" class="muted">Hay otro proyecto en marcha: este se podrá crear, pero no iniciar.</p>
    <form @submit.prevent="create">
      <label class="name"><span>Nombre</span><input v-model.trim="form.name" name="name" required autocomplete="off" /></label>
      <fieldset v-for="corner in ['min', 'max'] as const" :key="corner">
        <legend>{{ corner === 'min' ? 'Esquina menor (incluida)' : 'Esquina mayor (incluida)' }}</legend>
        <label v-for="axis in axes" :key="axis">
          <span>{{ axis.toUpperCase() }}</span>
          <input v-model.number="form[corner][axis]" :name="`${corner}-${axis}`" type="number" step="1" required />
        </label>
      </fieldset>
      <div class="numbers">
        <label v-for="field in numbers" :key="field.key">
          <span>{{ field.label }}</span>
          <input
            v-model.number="form[field.key]"
            :name="field.key"
            type="number"
            :step="field.key === 'maxBlocksPerSecond' ? 'any' : 1"
            required
          />
        </label>
      </div>
      <div class="actions">
        <button class="primary" :disabled="busy">Crear proyecto</button>
        <button v-if="cancellable" type="button" :disabled="busy" @click="$emit('done')">Cancelar</button>
      </div>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
    </form>
  </section>
</template>
