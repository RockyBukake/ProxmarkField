<script setup lang="ts">
import { computed } from 'vue'
import { Radio, Square } from 'lucide-vue-next'
import { useRfSessionStore } from '@/stores/rfSession'
import { useSettingsStore } from '@/stores/settings'
import { formatDuration } from '@/utils/format'

const rf = useRfSessionStore()
const settings = useSettingsStore()

const modeLabel = computed(() => {
  const kind = rf.active?.kind
  if (kind === 'emulate') return settings.t('rf.emulating')
  if (kind === 'sniff') return settings.t('rf.sniffing')
  if (kind === 'mfkey32') return settings.t('rf.mfkey32')
  return settings.t('rf.autopwn')
})
</script>

<template>
  <div v-if="rf.active && !rf.active.finished" class="rf-banner" role="status">
    <button class="rf-banner__info" @click="rf.sheetOpen = true">
      <span class="status-dot status-dot--busy status-dot--pulse" />
      <Radio :size="14" class="rf-banner__icon" />
      <span class="rf-banner__text truncate">
        <strong>{{ modeLabel }}</strong>
        <span class="mono"> · {{ rf.active.subtitle || rf.active.title }}</span>
        <span class="mono"> · {{ formatDuration(rf.elapsedSeconds) }}</span>
      </span>
    </button>

    <button
      class="btn btn--danger btn--sm rf-banner__stop"
      :disabled="rf.active.stopping"
      @click="rf.stop()"
    >
      <Square :size="12" fill="currentColor" />
      {{ rf.active.stopping ? settings.t('rf.stopping') : settings.t('rf.stop') }}
    </button>
  </div>
</template>

<style scoped>
.rf-banner {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 12px;
  border-bottom: 1px solid rgba(211, 160, 79, 0.4);
  background: var(--warning-dim);
}

.rf-banner__info {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 1;
  min-width: 0;
  min-height: 36px;
  color: var(--text);
  text-align: left;
  font-size: 12.5px;
}

.rf-banner__icon {
  color: var(--warning);
  flex: none;
}

.rf-banner__text {
  min-width: 0;
}

.rf-banner__stop {
  flex: none;
}
</style>
