<script setup lang="ts">
import { Copy, Terminal } from 'lucide-vue-next'
import { useRouter } from 'vue-router'
import Modal from './Modal.vue'
import { useSettingsStore } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import { copyText } from '@/utils/format'

const props = defineProps<{
  open: boolean
  command?: string
  output: string
  title?: string
}>()

const emit = defineEmits<{
  close: []
}>()

const router = useRouter()
const settings = useSettingsStore()
const toast = useToastStore()

async function copyOutput() {
  const payload = [props.command ? `> ${props.command}` : '', props.output].filter(Boolean).join('\n')
  try {
    await copyText(payload)
    toast.success(settings.t('toast.copied'))
  } catch {
    toast.error(settings.t('toast.copyFailed'))
  }
}

function openInTerminal() {
  emit('close')
  void router.push(
    props.command
      ? { name: 'terminal', query: { prefill: props.command } }
      : { name: 'terminal' },
  )
}
</script>

<template>
  <Modal
    :open="open"
    :title="title || settings.t('card.rawLog')"
    wide
    @close="emit('close')"
  >
    <div class="raw-drawer">
      <div v-if="command" class="raw-drawer__cmd mono">
        <span class="raw-drawer__prompt">pm3 ›</span>
        <span>{{ command }}</span>
      </div>
      <pre class="raw-drawer__pre mono">{{ output || '—' }}</pre>
    </div>

    <template #foot>
      <button class="btn btn--outline" @click="copyOutput">
        <Copy :size="15" />
        {{ settings.t('common.copy') }}
      </button>
      <button class="btn btn--primary" @click="openInTerminal">
        <Terminal :size="15" />
        {{ settings.t('card.openInTerminal') }}
      </button>
    </template>
  </Modal>
</template>

<style scoped>
.raw-drawer {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.raw-drawer__cmd {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--panel-inset);
  color: var(--text);
  word-break: break-all;
}

.raw-drawer__prompt {
  color: var(--accent);
  flex: none;
}

.raw-drawer__pre {
  margin: 0;
  padding: 12px;
  max-height: 52vh;
  overflow: auto;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--bg-deep);
  color: var(--text-soft);
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.55;
}
</style>
