<script setup lang="ts">
import { computed, ref } from 'vue';
import { alertText, time } from '../format';
import type { Alert } from '../types';

const props = defineProps<{ alerts: Alert[]; workerName: (id: number) => string }>();
const all = ref(false);
const shown = computed(() => (all.value ? props.alerts : props.alerts.slice(0, 4)));
const icon = { quota_reached: '■', rework: '↻', repeated_rework: '‼', lease_expired: '⏱', worker_disconnected: '✕', WAITING_FOR_OPERATOR: '▲', worker_dead: '†', threat_persists: '⚠', dead_stranded: '⚠', no_potions: '○', no_food: '○', no_pick: '▲', storage_full: '▲', wrong_server: '▲' };
</script>

<template>
  <section class="card alerts" aria-labelledby="alerts-title">
    <h2 id="alerts-title">Avisos <span v-if="alerts.length" class="count">{{ alerts.length }}</span></h2>
    <p v-if="!alerts.length" class="muted">Ninguno.</p>
    <ul v-else>
      <li v-for="(alert, i) in shown" :key="i" :data-kind="alert.kind">
        <span class="icon" aria-hidden="true">{{ icon[alert.kind] }}</span>
        <span>{{ alertText(alert, workerName) }}</span>
        <time class="muted">{{ time(alert.at) }}</time>
      </li>
    </ul>
    <button v-if="alerts.length > 4" class="plain" :aria-expanded="all" @click="all = !all">
      {{ all ? 'Ver solo los últimos' : `Ver los ${alerts.length}` }}
    </button>
  </section>
</template>
