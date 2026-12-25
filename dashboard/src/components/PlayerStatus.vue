<script setup lang="ts">
import { computed } from 'vue';
import { duration, whole } from '../format';
import type { WorkerStatus } from '../types';

const props = defineProps<{ status: WorkerStatus }>();

const items = computed(() => {
  const s = props.status;
  const all: { key: string; label: string; value: string | null; low?: boolean }[] = [
    { key: 'health', label: 'Vida', value: `${s.health}/20`, low: s.health <= 8 },
    { key: 'food', label: 'Hambre', value: `${s.food}/20`, low: s.food <= 6 },
    { key: 'haste', label: 'Prisa', value: s.hasteSeconds == null ? null : s.hasteSeconds ? duration(s.hasteSeconds) : 'no' },
    {
      key: 'pick',
      label: 'Pico',
      value: s.pickDurability == null ? null : `${s.pickDurability} %`,
      low: s.pickDurability != null && s.pickDurability <= 10,
    },
    { key: 'potions', label: 'Pociones', value: s.potions == null ? null : whole(s.potions) },
    { key: 'meals', label: 'Comida', value: s.foodItems == null ? null : whole(s.foodItems) },
    { key: 'slots', label: 'Casillas libres', value: whole(s.freeSlots) },
    { key: 'packs', label: 'En mochilas', value: s.packFreeSlots == null ? null : whole(s.packFreeSlots) },
    { key: 'position', label: 'Posición', value: `${s.position.x}, ${s.position.y}, ${s.position.z}` },
  ];
  return all.filter((item) => item.value !== null);
});
</script>

<template>
  <dl class="player">
    <div v-for="item in items" :key="item.key" :data-item="item.key" :class="{ bad: item.low }">
      <dt>{{ item.label }}</dt>
      <dd>{{ item.value }}<span v-if="item.low" class="flag"><span aria-hidden="true">⚠</span> bajo</span></dd>
    </div>
  </dl>
</template>
