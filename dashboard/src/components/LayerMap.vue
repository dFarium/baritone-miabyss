<script setup lang="ts">
import { computed, ref } from 'vue';
import { layerName, layerStatus, NO_DATA, sectorName, sectorStatus, whole } from '../format';
import type { Project, Sector, SectorStatus } from '../types';
import SectorIcon from './SectorIcon.vue';

const props = defineProps<{ project: Project; workerName: (id: number) => string }>();

/** Nulo: se sigue al piso abierto. */
const chosen = ref<number | null>(null);
const following = computed(() => props.project.progress.openLayer ?? props.project.layers.at(-1)!.number);
// Por número y no por posición: la rampa, si la hay, es el piso −1.
const layer = computed(
  () => props.project.layers.find((l) => l.number === (chosen.value ?? following.value)) ?? props.project.layers[0]!,
);
const columns = computed(() => Math.max(...layer.value.sectors.map((s) => s.ix)) + 1);
const dense = computed(() => columns.value > 10);
const selected = ref<string | null>(null);
const detail = computed(() => layer.value.sectors.find((s) => sectorName(s) === selected.value));
const states = Object.keys(sectorStatus) as SectorStatus[];

function describe(sector: Sector) {
  const parts = [`Sector ${sectorName(sector)}`, sectorStatus[sector.status]];
  if (sector.workerId) parts.push(props.workerName(sector.workerId));
  if (sector.reworkCount) parts.push(`rehecho ${sector.reworkCount} ${sector.reworkCount === 1 ? 'vez' : 'veces'}`);
  return parts.join(' · ');
}
</script>

<template>
  <section class="card map" aria-labelledby="map-title">
    <div class="card-head">
      <h2 id="map-title">Mapa: {{ layerName(layer.number) }}</h2>
      <label>
        Ver
        <select v-model="chosen">
          <option :value="null">el piso abierto</option>
          <option v-for="l in project.layers" :key="l.number" :value="l.number">
            {{ layerName(l.number) }} (Y {{ l.minY }}–{{ l.maxY }}), {{ layerStatus[l.status] }}
          </option>
        </select>
      </label>
    </div>
    <p class="muted axis">X →, Z ↓</p>
    <div class="scroll">
      <ul class="grid" :class="{ dense }" :style="{ '--columns': columns }" :aria-label="`Sectores: ${layerName(layer.number)}`">
        <li
          v-for="sector in layer.sectors"
          :key="sectorName(sector)"
          class="sector"
          :data-status="sector.status"
          tabindex="0"
          :aria-label="describe(sector)"
          :title="describe(sector)"
          @mouseenter="selected = sectorName(sector)"
          @focus="selected = sectorName(sector)"
        >
          <SectorIcon :status="sector.status" />
          <span v-if="!dense" class="label">{{ sectorStatus[sector.status] }}</span>
          <span v-if="!dense && sector.workerId" class="who">{{ workerName(sector.workerId) }}</span>
          <span v-if="sector.reworkCount" class="rework">↻{{ sector.reworkCount }}</span>
        </li>
      </ul>
    </div>
    <p class="detail" aria-live="polite">
      <template v-if="detail">
        {{ describe(detail) }}
        <!-- En un sector rehecho lo informado es del intento anterior: no se muestra. -->
        <template v-if="detail.status === 'mining' && !detail.reworkCount">
          · avance informado: {{ detail.blocksCleared ? `${whole(detail.blocksCleared)} bloques` : NO_DATA }}
        </template>
      </template>
      <span v-else class="muted">Señala un sector para ver su detalle.</span>
    </p>
    <ul class="legend" aria-label="Leyenda">
      <li v-for="state in states" :key="state">
        <span class="sector swatch" :data-status="state"><SectorIcon :status="state" /></span>
        {{ sectorStatus[state] }}
        <strong>{{ layer.sectors.filter((s) => s.status === state).length }}</strong>
      </li>
    </ul>
  </section>
</template>
