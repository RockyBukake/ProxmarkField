<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { Battery, ChevronDown, Terminal, X } from 'lucide-vue-next'
import BrandMark from './BrandMark.vue'
import { useConnectionStore } from '@/stores/connection'
import { useSettingsStore } from '@/stores/settings'

const router = useRouter()
const connection = useConnectionStore()
const settings = useSettingsStore()

const isConnecting = computed(() => connection.status === 'connecting' && !connection.isConnected)

const pillLabel = computed(() => {
  if (connection.isConnected) {
    const hw = connection.device?.target || connection.portLabel || settings.t('common.online')
    return hw.replace(/^BLE · /, '')
  }
  if (isConnecting.value) {
    return settings.t('common.connecting')
  }
  return settings.t('connect.tapToConnect')
})

const batteryPercent = computed(() => connection.battery?.percent ?? null)

function openQuickConnect() {
  connection.quickConnectOpen = true
}

function openTerminal() {
  void router.push('/terminal')
}
</script>

<template>
  <header class="mobile-header">
    <button
      class="device-pill"
      :class="{
        'device-pill--online': connection.isConnected,
        'device-pill--busy': isConnecting,
      }"
      @click="openQuickConnect"
    >
      <BrandMark :size="20" class="device-pill__brand" />
      <span
        class="status-dot"
        :class="
          connection.isConnected
            ? 'status-dot--online'
            : isConnecting
              ? 'status-dot--busy status-dot--pulse'
              : ''
        "
      />
      <span class="device-pill__label truncate">{{ pillLabel }}</span>
      <span v-if="connection.isConnected && batteryPercent !== null" class="device-pill__batt mono">
        <Battery :size="12" />
        {{ batteryPercent }}%
      </span>
      <ChevronDown :size="14" class="device-pill__chev" />
    </button>

    <div class="mobile-header__right">
      <button
        v-if="isConnecting"
        class="btn btn--outline btn--sm"
        @click="connection.cancelConnect()"
      >
        <X :size="14" />
        {{ settings.t('connect.cancelConnect') }}
      </button>

      <button
        class="icon-btn icon-btn--bordered"
        :aria-label="settings.t('nav.terminal')"
        :title="settings.t('nav.terminal')"
        @click="openTerminal"
      >
        <Terminal :size="17" />
      </button>
    </div>
  </header>
</template>

<style scoped>
.mobile-header {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 40;
  display: flex;
  align-items: center;
  gap: 8px;
  height: calc(var(--header-height) + env(safe-area-inset-top));
  padding: env(safe-area-inset-top) 12px 0;
  background: var(--bg-deep);
  border-bottom: 1px solid var(--border);
}

.device-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
  max-width: calc(100% - 60px);
  min-height: 40px;
  padding: 0 10px 0 8px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border);
  background: var(--panel);
  color: var(--text-soft);
  font-size: 12.5px;
  font-weight: 500;
}

.device-pill--online {
  border-color: var(--border-accent);
  color: var(--text);
}

.device-pill__brand,
.device-pill__chev {
  flex: none;
}

.device-pill__chev {
  color: var(--muted);
}

.device-pill__label {
  min-width: 0;
}

.device-pill__batt {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  flex: none;
  padding: 1px 5px;
  border-radius: var(--radius-xs);
  background: var(--panel-strong);
  font-size: 11px;
  color: var(--success);
}

.mobile-header__right {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-left: auto;
  flex: none;
}
</style>
