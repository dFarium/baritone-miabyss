<script setup lang="ts">
import { computed, ref } from 'vue';
import { useAction } from '../action';
import { api } from '../api';
import { projectStatus, whole } from '../format';
import type { Project } from '../types';

const props = defineProps<{ project: Project }>();
defineEmits<{ new: [] }>();

const { busy, error, run } = useAction();
const dialog = ref<HTMLDialogElement>();
const act = (action: 'start' | 'pause' | 'resume' | 'stop') => run(() => api('POST', `/projects/${props.project.id}/${action}`));

function stop() {
  dialog.value?.close();
  void act('stop');
}

const size = computed(() => {
  const { min, max } = props.project.config.box;
  return `${whole(max.x - min.x + 1)} × ${whole(max.z - min.z + 1)} y ${whole(max.y - min.y + 1)} de alto, desde ${min.x}, ${min.y}, ${min.z}`;
});
const icon = { created: '○', running: '▶', paused: '❚❚', stopped: '■', completed: '✓' };
</script>

<template>
  <section class="card project" aria-labelledby="project-title">
    <div>
      <h2 id="project-title">{{ project.name }}</h2>
      <p class="status" :data-status="project.status" data-testid="project-status">
        <span aria-hidden="true">{{ icon[project.status] }}</span> {{ projectStatus[project.status] }}
      </p>
      <p class="muted">{{ size }}</p>
    </div>
    <div class="actions">
      <button v-if="project.status === 'created'" class="primary" :disabled="busy" @click="act('start')">Iniciar</button>
      <button v-if="project.status === 'running'" :disabled="busy" @click="act('pause')">Pausar</button>
      <button v-if="project.status === 'paused'" class="primary" :disabled="busy" @click="act('resume')">Reanudar</button>
      <button
        v-if="['created', 'running', 'paused'].includes(project.status)"
        class="danger"
        :disabled="busy"
        @click="dialog?.showModal()"
      >
        Detener…
      </button>
      <button v-if="!['running', 'paused'].includes(project.status)" :disabled="busy" @click="$emit('new')">Nuevo proyecto</button>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>

    <dialog ref="dialog" aria-labelledby="stop-title">
      <h3 id="stop-title">¿Detener «{{ project.name }}»?</h3>
      <p>Los workers dejan de excavar. <strong>Un proyecto detenido no se puede reanudar.</strong> Si solo quieres parar un rato, usa Pausar.</p>
      <div class="actions">
        <button autofocus @click="dialog?.close()">No, seguir</button>
        <button class="danger solid" @click="stop">Sí, detener</button>
      </div>
    </dialog>
  </section>
</template>
