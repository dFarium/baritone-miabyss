<script setup lang="ts">
import { computed } from 'vue';
import { siteNames } from '../format';
import type { Config, Position, SiteCategory } from '../types';

const props = defineProps<{ config: Config }>();
const at = (p: Position) => `${p.x}, ${p.y}, ${p.z}`;

const groups = computed(() =>
  (Object.keys(siteNames) as SiteCategory[])
    .map((category) => ({
      category,
      // En el cuarto seguro solo cuenta dónde pararse; en los demás, el cofre.
      sites: props.config.storage.filter((s) => s.category === category).map((s) => at(category === 'safe' ? s.stand : s.chest)),
    }))
    .filter((group) => group.sites.length),
);
</script>

<template>
  <section class="card logistics" aria-labelledby="logistics-title">
    <h2 id="logistics-title">Logística <span class="muted">sitios declarados, en x, y, z</span></h2>
    <p v-if="!groups.length" class="muted">Este proyecto no declara ningún sitio.</p>
    <dl v-else>
      <div v-for="group in groups" :key="group.category" :data-category="group.category">
        <dt>{{ siteNames[group.category] }}</dt>
        <dd v-for="(site, i) in group.sites" :key="i">{{ site }}</dd>
      </div>
    </dl>
  </section>
</template>
