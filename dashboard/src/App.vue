<script setup lang="ts">
import { computed, ref } from 'vue';
import AlertList from './components/AlertList.vue';
import CreateProject from './components/CreateProject.vue';
import LayerMap from './components/LayerMap.vue';
import LogisticsPanel from './components/LogisticsPanel.vue';
import ProgressPanel from './components/ProgressPanel.vue';
import ProjectHeader from './components/ProjectHeader.vue';
import SettingsPanel from './components/SettingsPanel.vue';
import SitesPanel from './components/SitesPanel.vue';
import WorkerList from './components/WorkerList.vue';
import { useLive } from './connection';
import { duration } from './format';

const live = useLive();
const creating = ref(false);

const project = computed(() => live.state?.project ?? null);
const workers = computed(() => live.state?.workers ?? []);
const workerName = (id: number) => workers.value.find((w) => w.id === id)?.name ?? `worker ${id}`;
const age = computed(() => (live.receivedAt ? (live.now - live.receivedAt) / 1000 : 0));
/** Segundos desde un instante del orquestador, sin depender del reloj del navegador. */
const since = (iso: string) => (Date.parse(live.state!.serverTime) - Date.parse(iso)) / 1000 + age.value;
const active = computed(() => project.value?.status === 'running' || project.value?.status === 'paused');
const showCreate = computed(() => live.state !== null && (!project.value || creating.value));
</script>

<template>
  <header class="top">
    <h1>Excavación</h1>
    <p class="link" :class="live.current ? 'ok' : 'bad'" role="status">
      <span aria-hidden="true">{{ live.current ? '●' : '✕' }}</span>
      {{ live.current ? 'En vivo' : live.state ? 'Sin conexión' : 'Conectando…' }}
    </p>
  </header>

  <div v-if="!live.current && (live.problem || live.state)" class="banner" role="alert">
    <strong>{{
      live.problem === 'database' ? 'El orquestador no puede leer su base de datos.' : 'Se perdió la conexión con el orquestador.'
    }}</strong>
    <span v-if="live.state">Lo que ves es de hace {{ duration(age) }} y puede no ser cierto. Reintentando…</span>
    <span v-else>Reintentando…</span>
  </div>

  <main v-if="live.state" :class="{ stale: !live.current }" :inert="!live.current">
    <ProjectHeader v-if="project" :project="project" @new="creating = true" />
    <AlertList :alerts="live.state.alerts" :worker-name="workerName" />
    <CreateProject
      v-if="showCreate"
      :cancellable="project !== null"
      :blocked="active"
      @done="creating = false"
    />
    <template v-if="project">
      <ProgressPanel :project="project" />
      <div class="columns">
        <LayerMap :key="project.id" :project="project" :worker-name="workerName" />
        <SettingsPanel :key="project.id" :config="project.config" />
      </div>
    </template>
    <WorkerList :workers="workers" :since="since" />
    <LogisticsPanel v-if="project" :config="project.config" />
    <SitesPanel
      v-if="project && !showCreate && (project.status === 'created' || project.status === 'paused')"
      :key="project.id"
      :config="project.config"
    />
  </main>
</template>
