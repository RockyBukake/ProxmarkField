<script setup lang="ts">
import { ref, watch } from 'vue'
import { ShieldAlert } from 'lucide-vue-next'
import Modal from './Modal.vue'
import { useAuthGuard } from '@/composables/useAuthGuard'
import { useSettingsStore } from '@/stores/settings'

const settings = useSettingsStore()
const guard = useAuthGuard()
const checked = ref(false)

watch(
  () => guard.open.value,
  (isOpen) => {
    if (isOpen) checked.value = false
  },
)
</script>

<template>
  <Modal
    :open="guard.open.value"
    :title="settings.t('safety.authTitle')"
    :subtitle="guard.actionLabel.value || undefined"
    @close="guard.cancel()"
  >
    <div class="auth-guard">
      <div class="auth-guard__callout">
        <ShieldAlert :size="20" class="auth-guard__icon" />
        <p>{{ settings.t('safety.authBody') }}</p>
      </div>

      <label class="auth-guard__check">
        <input v-model="checked" type="checkbox" />
        <span>{{ settings.t('safety.authCheck') }}</span>
      </label>
    </div>

    <template #foot>
      <button class="btn btn--outline" @click="guard.cancel()">
        {{ settings.t('common.cancel') }}
      </button>
      <button class="btn btn--primary" :disabled="!checked" @click="guard.confirm()">
        {{ settings.t('safety.authProceed') }}
      </button>
    </template>
  </Modal>
</template>

<style scoped>
.auth-guard {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.auth-guard__callout {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-md);
  background: var(--warning-dim);
  color: var(--text-soft);
  font-size: 13px;
  line-height: 1.5;
}

.auth-guard__icon {
  color: var(--warning);
  flex: none;
  margin-top: 2px;
}

.auth-guard__check {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 44px;
  padding: 6px 8px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--panel-inset);
  cursor: pointer;
  font-size: 13px;
  color: var(--text);
}

.auth-guard__check input {
  width: 18px;
  height: 18px;
  accent-color: var(--accent);
  flex: none;
}
</style>
