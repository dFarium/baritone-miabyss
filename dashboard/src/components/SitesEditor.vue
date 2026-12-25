<script setup lang="ts">
import { ref } from 'vue';
import { siteKinds } from '../format';
import { useServers } from '../servers';
import { emptyPoint, parseSites, type SitesDraft } from '../sites';
import type { SiteCategory } from '../types';
import CoordInputs from './CoordInputs.vue';

// El borrador es del formulario que lo contiene y se edita en el sitio.
const props = defineProps<{ draft: SitesDraft }>();
const categories = Object.keys(siteKinds) as SiteCategory[];
const chestLabel = (category: SiteCategory) => (category === 'crafting' ? 'Mesa' : category === 'lava' ? 'Lava' : 'Cofre');

const addSite = () => props.draft.storage.push({ category: 'stone', chest: emptyPoint(), stand: emptyPoint() });
const addAccess = () => props.draft.openings.push({ min: emptyPoint(), max: emptyPoint() });

const pasted = ref('');
const pasteAs = ref<SiteCategory>('stone');
const pasteError = ref('');
function paste() {
  pasteError.value = '';
  try {
    props.draft.storage.push(...parseSites(pasted.value, pasteAs.value));
    pasted.value = '';
  } catch (failure) {
    pasteError.value = (failure as Error).message;
  }
}

const { servers, busy, error, add, remove } = useServers();
const address = ref('');
async function addServer() {
  if (address.value && (await add(address.value))) address.value = '';
}
</script>

<template>
  <div class="sites">
    <h3>Sitios</h3>
    <p v-if="!draft.storage.length" class="muted">Ninguno declarado.</p>
    <div v-for="(row, i) in draft.storage" :key="i" class="site" data-testid="site">
      <label>
        <span>Sitio {{ i + 1 }}</span>
        <select v-model="row.category" :name="`site-${i}-category`">
          <option v-for="category in categories" :key="category" :value="category">{{ siteKinds[category] }}</option>
        </select>
      </label>
      <CoordInputs v-if="row.category !== 'safe'" :point="row.chest" :label="chestLabel(row.category)" :name="`site-${i}-chest`" />
      <CoordInputs :point="row.stand" label="Se para en" :name="`site-${i}-stand`" />
      <button type="button" :aria-label="`Quitar el sitio ${i + 1}`" @click="draft.storage.splice(i, 1)">Quitar</button>
    </div>
    <div class="actions"><button type="button" @click="addSite">Añadir sitio</button></div>

    <details>
      <summary>Pegar varios de una categoría</summary>
      <label>
        <span>Categoría</span>
        <select v-model="pasteAs" name="paste-category">
          <option v-for="category in categories" :key="category" :value="category">{{ siteKinds[category] }}</option>
        </select>
      </label>
      <label>
        <span>Una línea por sitio: cofre y donde pararse, «x y z  x y z» (cuarto seguro: «x y z»)</span>
        <textarea v-model="pasted" name="paste" rows="4"></textarea>
      </label>
      <div class="actions"><button type="button" :disabled="!pasted.trim()" @click="paste">Añadir líneas</button></div>
      <p v-if="pasteError" class="error" role="alert">{{ pasteError }}</p>
    </details>

    <h3>Accesos <span class="muted">cajas donde no se excava ni se parcha</span></h3>
    <div v-for="(row, i) in draft.openings" :key="i" class="site" data-testid="access">
      <CoordInputs :point="row.min" :label="`Acceso ${i + 1}, esquina menor`" :name="`access-${i}-min`" />
      <CoordInputs :point="row.max" label="Esquina mayor" :name="`access-${i}-max`" />
      <button type="button" :aria-label="`Quitar el acceso ${i + 1}`" @click="draft.openings.splice(i, 1)">Quitar</button>
    </div>
    <div class="actions"><button type="button" @click="addAccess">Añadir acceso</button></div>

    <h3>Servidor de destino</h3>
    <p class="muted">Por ahora los workers solo entran a 127.0.0.1</p>
    <label>
      <span>Servidor</span>
      <select v-model="draft.server" name="server">
        <option value="">Sin servidor de destino</option>
        <option v-for="server in servers" :key="server" :value="server">{{ server }}</option>
      </select>
    </label>
    <ul class="servers">
      <li v-for="server in servers" :key="server" :data-server="server">
        <span>{{ server }}</span>
        <button v-if="server !== '127.0.0.1'" type="button" :disabled="busy" :aria-label="`Quitar ${server}`" @click="remove(server)">
          Quitar
        </button>
      </li>
    </ul>
    <div class="add">
      <label><span>Servidor nuevo (host o host:puerto)</span><input v-model.trim="address" name="address" autocomplete="off" @keydown.enter.prevent="addServer" /></label>
      <button type="button" :disabled="busy || !address" @click="addServer">Añadir servidor</button>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
  </div>
</template>
