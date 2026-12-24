<script setup lang="ts">
import type { SectorStatus } from '../types';

defineProps<{ status: SectorStatus }>();
</script>

<template>
  <svg class="sector-icon" viewBox="0 0 16 16" aria-hidden="true">
    <rect v-if="status === 'pending'" x="3" y="3" width="10" height="10" rx="2" stroke-dasharray="3 2" />
    <path v-else-if="status === 'mining'" d="M3 7C6 2 10 2 13 7M8 4v10" />
    <template v-else-if="status === 'mined'">
      <circle cx="8" cy="8" r="5" />
      <path class="filled" d="M8 3a5 5 0 0 1 0 10z" />
    </template>
    <template v-else-if="status === 'verifying'">
      <circle cx="7" cy="7" r="4" />
      <path d="M10 10l3.5 3.5" />
    </template>
    <path v-else d="M3 8.5l3.5 3.5L13 4.5" />
  </svg>
</template>
