import { computed, ref } from 'vue'
import { defineStore } from 'pinia'

/** 主题模式：暖白（默认）与暗色。 */
export const THEMES = ['light', 'dark'] as const
export type ThemeMode = (typeof THEMES)[number]

/** 强调色：单一强调色的四档选择，状态色不随其变化。 */
export const ACCENTS = ['terracotta', 'pine', 'ochre', 'plum'] as const
export type AccentName = (typeof ACCENTS)[number]

export const THEME_LABELS: Record<ThemeMode, string> = {
  light: '暖白',
  dark: '暗色'
}

export const ACCENT_LABELS: Record<AccentName, string> = {
  terracotta: '赤陶',
  pine: '松绿',
  ochre: '赭石',
  plum: '梅紫'
}

/** 色点预览值，仅用于顶栏选择器；实际渲染取值由 styles.css 的令牌决定。 */
export const ACCENT_SWATCHES: Record<AccentName, string> = {
  terracotta: '#a3422b',
  pine: '#2f6b4f',
  ochre: '#8a5a12',
  plum: '#8a3f5c'
}

export const THEME_STORAGE_KEY = 'agentops-theme'
export const ACCENT_STORAGE_KEY = 'agentops-accent'

function isTheme(value: unknown): value is ThemeMode {
  return typeof value === 'string' && (THEMES as readonly string[]).includes(value)
}

function isAccent(value: unknown): value is AccentName {
  return typeof value === 'string' && (ACCENTS as readonly string[]).includes(value)
}

function readStorage(key: string): string | null {
  try {
    return window.localStorage.getItem(key)
  } catch {
    return null
  }
}

function writeStorage(key: string, value: string): void {
  try {
    window.localStorage.setItem(key, value)
  } catch {
    /* 隐私模式或存储被禁用时忽略：主题仍对当前会话生效。 */
  }
}

/** 把主题落到文档根节点：属性驱动令牌，dark 类驱动 Element Plus 暗色变量。 */
function applyToDocument(theme: ThemeMode, accent: AccentName): void {
  if (typeof document === 'undefined') return
  const root = document.documentElement
  root.setAttribute('data-theme', theme)
  root.setAttribute('data-accent', accent)
  root.classList.toggle('dark', theme === 'dark')
  root.style.colorScheme = theme
}

export const useThemeStore = defineStore('theme', () => {
  const initialTheme = readStorage(THEME_STORAGE_KEY)
  const initialAccent = readStorage(ACCENT_STORAGE_KEY)

  const theme = ref<ThemeMode>(isTheme(initialTheme) ? initialTheme : 'light')
  const accent = ref<AccentName>(isAccent(initialAccent) ? initialAccent : 'terracotta')

  const isDark = computed(() => theme.value === 'dark')
  const themeLabel = computed(() => THEME_LABELS[theme.value])
  const accentLabel = computed(() => ACCENT_LABELS[accent.value])

  /** 初始化：应用挂载后调用一次，让 store 状态与首屏脚本写入的属性一致。 */
  function init(): void {
    applyToDocument(theme.value, accent.value)
  }

  function setTheme(next: ThemeMode): void {
    if (!isTheme(next)) return
    theme.value = next
    writeStorage(THEME_STORAGE_KEY, next)
    applyToDocument(theme.value, accent.value)
  }

  function setAccent(next: AccentName): void {
    if (!isAccent(next)) return
    accent.value = next
    writeStorage(ACCENT_STORAGE_KEY, next)
    applyToDocument(theme.value, accent.value)
  }

  function toggleTheme(): void {
    setTheme(theme.value === 'dark' ? 'light' : 'dark')
  }

  /** 回到默认暖白 + 赤陶，用于演示前重置。 */
  function reset(): void {
    setTheme('light')
    setAccent('terracotta')
  }

  return {
    theme,
    accent,
    isDark,
    themeLabel,
    accentLabel,
    init,
    setTheme,
    setAccent,
    toggleTheme,
    reset
  }
})
