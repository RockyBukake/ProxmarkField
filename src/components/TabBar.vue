<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { Cpu, CreditCard, Radio, Wrench } from 'lucide-vue-next'
import { useSettingsStore } from '@/stores/settings'

const route = useRoute()
const settings = useSettingsStore()

const items = computed(() => [
  { name: 'scan', to: '/', label: settings.t('nav.scan'), icon: Radio },
  { name: 'cards', to: '/cards', label: settings.t('nav.cards'), icon: CreditCard },
  { name: 'tools', to: '/tools', label: settings.t('nav.tools'), icon: Wrench },
  { name: 'device', to: '/device', label: settings.t('nav.device'), icon: Cpu },
])

function isActive(name: string) {
  if (route.name === name) return true
  if (name === 'cards' && route.name === 'files') return true
  if (name === 'device' && route.name === 'flash') return true
  return false
}
</script>

<template>
  <nav class="tabbar" :aria-label="settings.t('nav.main')">
    <div class="tabbar__inner">
      <RouterLink
        v-for="item in items"
        :key="item.name"
        :to="item.to"
        replace
        class="tab"
        :class="{ 'tab--active': isActive(item.name) }"
      >
        <component :is="item.icon" :size="20" :stroke-width="1.8" class="tab__icon" />
        <span class="tab__label">{{ item.label }}</span>
      </RouterLink>
    </div>
  </nav>
</template>

<style scoped>
.tabbar {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 50;
  background: var(--bg-deep);
  border-top: 1px solid var(--border);
  padding: 0 8px env(safe-area-inset-bottom);
}

.tabbar__inner {
  display: flex;
  align-items: stretch;
  height: var(--tabbar-height);
}

.tab {
  display: flex;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  min-height: 48px;
  color: var(--faint);
  transition: color var(--transition);
  -webkit-tap-highlight-color: transparent;
}

.tab__icon {
  flex: none;
}

.tab__label {
  font-size: 11px;
  font-weight: 500;
  letter-spacing: 0.01em;
}

.tab--active {
  color: var(--accent);
}
</style>
