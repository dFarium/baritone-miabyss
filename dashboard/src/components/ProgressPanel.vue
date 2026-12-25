<script setup lang="ts">
import { computed } from 'vue';
import { decimal, duration, layerStatus, NO_DATA, whole } from '../format';
import type { Project } from '../types';

const props = defineProps<{ project: Project }>();
const progress = computed(() => props.project.progress);
const percent = computed(() => (progress.value.clearedBlocks / progress.value.totalBlocks) * 100);
const open = computed(() => props.project.layers.find((l) => l.number === progress.value.openLayer));
const config = computed(() => props.project.config);
const floors = computed(() => props.project.layers.filter((l) => l.number >= 0).length);
// Solo con el proyecto en marcha y el ritmo conocido; el orquestador ya lo deja vacío si no.
const remaining = computed(() => (props.project.status === 'running' ? progress.value.remainingSeconds : null));
const quotas = computed(() => [
  { name: 'stone', deposited: config.value.stoneDeposited, quota: config.value.stoneQuota, reached: config.value.stoneReached },
  { name: 'cobblestone', deposited: config.value.cobbleDeposited, quota: config.value.cobbleQuota, reached: config.value.cobbleReached },
]);
</script>

<template>
  <section class="tiles" aria-label="Progreso">
    <div class="card tile wide">
      <h3>Volumen despejado</h3>
      <p class="figure" data-testid="cleared">{{ decimal(Math.floor(percent * 10) / 10) }} %</p>
      <meter min="0" :max="progress.totalBlocks" :value="progress.clearedBlocks" aria-label="Volumen despejado"></meter>
      <p class="muted">{{ whole(progress.clearedBlocks) }} de {{ whole(progress.totalBlocks) }} bloques</p>
    </div>
    <div class="card tile">
      <h3>Piso abierto</h3>
      <p class="figure">{{ open ? (open.number < 0 ? 'Rampa' : `${open.number + 1} de ${floors}`) : '—' }}</p>
      <p class="muted">
        {{ open ? `Y ${open.minY} a ${open.maxY} · ${layerStatus[open.status]} · ${open.verifiedSectors}/${open.totalSectors} verificados` : 'Ninguno: todo terminado' }}
      </p>
    </div>
    <div class="card tile">
      <h3>Ritmo (último minuto)</h3>
      <p class="figure" :class="{ none: progress.blocksPerSecond == null }" data-testid="rate">
        {{ progress.blocksPerSecond == null ? NO_DATA : decimal(progress.blocksPerSecond) }}
      </p>
      <p class="muted">bloques despejados por segundo</p>
    </div>
    <div v-if="remaining != null" class="card tile" data-testid="remaining">
      <h3>Tiempo restante</h3>
      <p class="figure">≈ {{ duration(remaining) }}</p>
      <p class="muted">Estimación al ritmo actual, sin contar repasos</p>
    </div>
    <div v-for="item in quotas" :key="item.name" class="card tile">
      <h3>Cuota de {{ item.name }}</h3>
      <p class="figure">{{ whole(item.deposited) }}</p>
      <meter min="0" :max="item.quota" :value="Math.min(item.deposited, item.quota)" :aria-label="`Cuota de ${item.name}`"></meter>
      <p class="muted">de {{ whole(item.quota) }}{{ item.reached ? ' · llena' : '' }}</p>
    </div>
  </section>
</template>
