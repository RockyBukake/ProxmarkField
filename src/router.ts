import { createRouter, createWebHashHistory } from 'vue-router'
import ScanView from '@/views/ScanView.vue'
import { useSettingsStore } from '@/stores/settings'
import { useFirmwareStore } from '@/stores/firmware'
import { useToastStore } from '@/stores/toast'
import type { TranslationKey } from '@/i18n/en'

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    {
      path: '/',
      name: 'scan',
      component: ScanView,
      meta: { title: 'nav.scan' },
    },
    {
      path: '/cards',
      name: 'cards',
      component: () => import('@/views/CardsView.vue'),
      meta: { title: 'nav.cards' },
    },
    {
      path: '/tools',
      name: 'tools',
      component: () => import('@/views/ToolsView.vue'),
      meta: { title: 'nav.tools' },
    },
    {
      path: '/device',
      name: 'device',
      component: () => import('@/views/DeviceView.vue'),
      meta: { title: 'nav.device' },
    },
    {
      path: '/files',
      name: 'files',
      component: () => import('@/views/FilesView.vue'),
      meta: { title: 'nav.rawFiles' },
    },
    {
      path: '/terminal',
      name: 'terminal',
      component: () => import('@/views/TerminalView.vue'),
      meta: { title: 'nav.terminal' },
    },
    {
      path: '/flash',
      name: 'flash',
      component: () => import('@/views/FlashView.vue'),
      meta: { title: 'flash.title' },
    },
    {
      path: '/settings',
      redirect: '/device',
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/',
    },
  ],
  scrollBehavior() {
    return { top: 0 }
  },
})

router.beforeEach((to) => {
  if (to.name === 'flash') return true
  const firmware = useFirmwareStore()
  if (!firmware.flashing) return true
  const settings = useSettingsStore()
  const toast = useToastStore()
  toast.warning(settings.t('flash.flashInProgress'), settings.t('flash.flashInProgressBody'))
  return false
})

export type TabRoute = 'scan' | 'cards' | 'tools' | 'device'

const tabRoutes = new Set<string>(['scan', 'cards', 'tools', 'device'])
let lastTab: TabRoute = 'scan'
let lastBackAt = 0
const EXIT_WINDOW_MS = 2000

function isTabRoute(name: unknown): name is TabRoute {
  return typeof name === 'string' && tabRoutes.has(name)
}

router.afterEach((to) => {
  if (isTabRoute(to.name)) {
    lastTab = to.name
    lastBackAt = 0
  }
  const settings = useSettingsStore()
  const title = to.meta?.title as TranslationKey | undefined
  document.title = title ? `${settings.t(title)} · Proxmark Field` : 'Proxmark Field'
})

declare global {
  interface Window {
    __pm3HandleBack?: () => boolean
  }
}

export function installBackHandler() {
  if (typeof window === 'undefined') return
  const settings = useSettingsStore()
  const toast = useToastStore()
  window.__pm3HandleBack = () => {
    const current = router.currentRoute.value
    if (isTabRoute(current.name)) {
      const now = Date.now()
      if (now - lastBackAt > EXIT_WINDOW_MS) {
        lastBackAt = now
        toast.info(settings.t('shell.pressBackAgain'))
        return true
      }
      lastBackAt = 0
      return false
    }
    if (current.name === 'files') {
      void router.replace({ name: 'cards' })
      return true
    }
    void router.replace({ name: lastTab })
    return true
  }
}

const viewPreloaders = [
  () => import('@/views/CardsView.vue'),
  () => import('@/views/ToolsView.vue'),
  () => import('@/views/DeviceView.vue'),
  () => import('@/views/FilesView.vue'),
  () => import('@/views/TerminalView.vue'),
  () => import('@/views/FlashView.vue'),
]

let viewsPreloaded = false

export function preloadViews() {
  if (viewsPreloaded) return
  viewsPreloaded = true
  const mobile = window.matchMedia('(max-width: 860px)').matches
  const preloaders = mobile ? viewPreloaders.slice(0, 3) : viewPreloaders
  window.setTimeout(() => {
    for (const load of preloaders) void load()
  }, 700)
}
