<script setup lang="ts">
import { computed, ref } from 'vue';
import { useAction } from '../action';
import { api } from '../api';
import { duration, layerName, NO_DATA, sectorName, whole, workerState } from '../format';
import type { Worker } from '../types';
import PlayerStatus from './PlayerStatus.vue';

const props = defineProps<{ workers: Worker[]; since: (iso: string) => number }>();
const connected = computed(() => props.workers.filter((w) => w.connected).length);

const name = ref('');
/** Solo vive aquí mientras está en pantalla: ni se guarda ni se registra. */
const created = ref<{ name: string; token: string } | null>(null);
/** Qué se copió por última vez. */
const copied = ref<'token' | 'file' | null>(null);
// El mod solo acepta 127.0.0.1, también si la página se abrió como `localhost`.
const address = location.host.replace(/^localhost(?=:|$)/, '127.0.0.1');
const workerFile = computed(() => JSON.stringify({ orchestrator: address, token: created.value?.token }, null, 2));
const { busy, error, run } = useAction();
const revive = useAction();
const reactivate = (w: Worker) => revive.run(() => api('POST', `/workers/${w.id}/reactivate`));

async function add() {
  copied.value = null;
  if (await run(async () => (created.value = await api('POST', '/workers', { name: name.value })))) name.value = '';
}
async function copy(what: 'token' | 'file') {
  await navigator.clipboard.writeText(what === 'token' ? created.value!.token : workerFile.value);
  copied.value = what;
}
const task = (w: Worker) => (w.task ? (w.task === 'mine' ? 'Excavar' : 'Repasar') : null);
</script>

<template>
  <section class="card workers" aria-labelledby="workers-title">
    <h2 id="workers-title">Workers <span class="muted" data-testid="connected">{{ connected }} de {{ workers.length }} conectados</span></h2>
    <div v-if="workers.length" class="scroll">
      <table>
        <thead>
          <tr>
            <th scope="col">Nombre</th>
            <th scope="col">Conexión</th>
            <th scope="col">Estado</th>
            <th scope="col">Sector</th>
            <th scope="col">Avance del sector</th>
            <th scope="col">Último latido</th>
            <th scope="col">Jugador</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="w in workers" :key="w.id" :data-connected="w.connected">
            <th scope="row">{{ w.name }}</th>
            <td data-label="Conexión">
              <span :class="w.connected ? 'ok' : 'bad'">
                <span aria-hidden="true">{{ w.connected ? '●' : '✕' }}</span> {{ w.connected ? 'Conectado' : 'Desconectado' }}
              </span>
            </td>
            <td data-label="Estado">
              {{ workerState(w.state) }}
              <button v-if="w.dead" :disabled="revive.busy.value" :aria-label="`Reactivar ${w.name}`" @click="reactivate(w)">Reactivar</button>
            </td>
            <td data-label="Sector">
              <template v-if="w.sector">{{ task(w) }} {{ w.layer! < 0 ? 'Rampa' : `${sectorName(w.sector)} · ${layerName(w.layer!)}` }}</template>
              <span v-else class="muted">ninguno</span>
            </td>
            <td data-label="Avance">
              <template v-if="w.task === 'mine' && w.blocks != null">
                <meter min="0" :max="w.sectorBlocks!" :value="Math.min(w.blocks, w.sectorBlocks!)" :aria-label="`Avance de ${w.name}`"></meter>
                {{ whole(Math.min(w.blocks, w.sectorBlocks!)) }} / {{ whole(w.sectorBlocks!) }}
              </template>
              <span v-else class="muted">{{ w.sector ? NO_DATA : '—' }}</span>
            </td>
            <td data-label="Último latido">{{ w.lastSeenAt ? `hace ${duration(since(w.lastSeenAt))}` : NO_DATA }}</td>
            <td data-label="Jugador">
              <PlayerStatus v-if="w.status" :status="w.status" />
              <span v-else class="muted">{{ w.connected ? NO_DATA : '—' }}</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-else class="muted">Todavía no hay ninguno dado de alta.</p>
    <p v-if="revive.error.value" class="error" role="alert">{{ revive.error.value }}</p>

    <form class="add" @submit.prevent="add">
      <label><span>Nombre del worker nuevo</span><input v-model.trim="name" name="worker" required autocomplete="off" /></label>
      <button :disabled="busy">Dar de alta</button>
    </form>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <div v-if="created" class="token" role="status">
      <p><strong>Token de {{ created.name }}.</strong> Cópialo ahora: no se volverá a mostrar.</p>
      <code data-testid="token">{{ created.token }}</code>
      <p>Para un juego normal, guárdalo así en <code>config/worker.json</code>, dentro de la carpeta del juego de esa instancia:</p>
      <pre data-testid="worker-file">{{ workerFile }}</pre>
      <div class="actions">
        <button @click="copy('token')">{{ copied === 'token' ? 'Copiado' : 'Copiar token' }}</button>
        <button @click="copy('file')">{{ copied === 'file' ? 'Copiado' : 'Copiar worker.json' }}</button>
        <button @click="created = null">Ya lo guardé</button>
      </div>
    </div>
  </section>
</template>
