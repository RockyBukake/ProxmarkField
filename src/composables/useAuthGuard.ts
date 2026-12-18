import { ref } from 'vue'
import { useSettingsStore } from '@/stores/settings'

const open = ref(false)
const actionLabel = ref('')
let resolver: ((allowed: boolean) => void) | null = null

export function useAuthGuard() {
  const settings = useSettingsStore()

  function requestAuthorization(label = ''): Promise<boolean> {
    if (settings.authorizationAcknowledged) {
      return Promise.resolve(true)
    }
    if (resolver) {
      resolver(false)
      resolver = null
    }
    actionLabel.value = label
    open.value = true
    return new Promise<boolean>((resolve) => {
      resolver = resolve
    })
  }

  function confirm() {
    settings.setAuthorizationAcknowledged(true)
    open.value = false
    const done = resolver
    resolver = null
    done?.(true)
  }

  function cancel() {
    open.value = false
    const done = resolver
    resolver = null
    done?.(false)
  }

  return {
    open,
    actionLabel,
    requestAuthorization,
    confirm,
    cancel,
  }
}
