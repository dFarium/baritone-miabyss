<script setup lang="ts">
import type { Point } from '../sites';

defineProps<{ point: Point; label: string; name: string }>();
const axes = ['x', 'y', 'z'] as const;
</script>

<template>
  <fieldset class="coords">
    <legend>{{ label }}</legend>
    <input
      v-for="axis in axes"
      :key="axis"
      v-model.number="point[axis]"
      :name="`${name}-${axis}`"
      :aria-label="`${label}, ${axis.toUpperCase()}`"
      :placeholder="axis"
      type="number"
      step="1"
    />
  </fieldset>
</template>
