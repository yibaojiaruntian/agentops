import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useThemeStore, ACCENTS, THEMES, THEME_LABELS, ACCENT_LABELS } from '@/stores/theme'

function resetDocument() {
  const root = document.documentElement
  root.removeAttribute('data-theme')
  root.removeAttribute('data-accent')
  root.classList.remove('dark')
  root.style.colorScheme = ''
  window.localStorage.clear()
}

beforeEach(() => {
  resetDocument()
  setActivePinia(createPinia())
});

afterEach(() => {
  resetDocument()
  vi.restoreAllMocks()
});

describe('theme store 主题与强调色', () => {
  it('默认暖白 + 赤陶，并暴露四种强调色与两种主题', () => {
    const theme = useThemeStore()
    expect(theme.theme).toBe('light')
    expect(theme.accent).toBe('terracotta')
    expect(theme.isDark).toBe(false)
    expect(theme.themeLabel).toBe('暖白')
    expect(theme.accentLabel).toBe('赤陶')
    expect(THEMES).toEqual(['light', 'dark'])
    expect(ACCENTS).toEqual(['terracotta', 'pine', 'ochre', 'plum'])
    expect(THEME_LABELS.dark).toBe('暗色')
    expect(ACCENT_LABELS.pine).toBe('松绿')
  });

  it('init 把主题与强调色写到文档根节点', () => {
    const theme = useThemeStore()
    theme.init()
    const root = document.documentElement
    expect(root.getAttribute('data-theme')).toBe('light')
    expect(root.getAttribute('data-accent')).toBe('terracotta')
    expect(root.classList.contains('dark')).toBe(false)
    expect(root.style.colorScheme).toBe('light')
  });

  it('切换暗色会同时写 data-theme、dark 类与 color-scheme', () => {
    const theme = useThemeStore()
    theme.setTheme('dark')
    const root = document.documentElement
    expect(theme.isDark).toBe(true)
    expect(root.getAttribute('data-theme')).toBe('dark')
    expect(root.classList.contains('dark')).toBe(true)
    expect(root.style.colorScheme).toBe('dark')
  });

  it('toggleTheme 在暖白与暗色之间来回切换', () => {
    const theme = useThemeStore()
    theme.toggleTheme()
    expect(theme.theme).toBe('dark')
    theme.toggleTheme()
    expect(theme.theme).toBe('light')
  });

  it('切换强调色只改 data-accent，不改主题', () => {
    const theme = useThemeStore()
    theme.init()
    theme.setAccent('plum')
    const root = document.documentElement
    expect(root.getAttribute('data-accent')).toBe('plum')
    expect(root.getAttribute('data-theme')).toBe('light')
    expect(theme.theme).toBe('light')
  });

  it('非法取值被忽略，状态保持不变', () => {
    const theme = useThemeStore()
    theme.setTheme('sepia' as never)
    theme.setAccent('rainbow' as never)
    expect(theme.theme).toBe('light')
    expect(theme.accent).toBe('terracotta')
  });

  it('选择写入 localStorage，重建 store 后仍是上次的选择', () => {
    const first = useThemeStore()
    first.setTheme('dark')
    first.setAccent('ochre')
    expect(window.localStorage.getItem('agentops-theme')).toBe('dark')
    expect(window.localStorage.getItem('agentops-accent')).toBe('ochre')

    setActivePinia(createPinia())
    const second = useThemeStore()
    expect(second.theme).toBe('dark')
    expect(second.accent).toBe('ochre')
  });

  it('存储里的非法值回落到默认值', () => {
    window.localStorage.setItem('agentops-theme', 'neon')
    window.localStorage.setItem('agentops-accent', 'gold')
    const theme = useThemeStore()
    expect(theme.theme).toBe('light')
    expect(theme.accent).toBe('terracotta')
  });

  it('reset 回到暖白 + 赤陶', () => {
    const theme = useThemeStore()
    theme.setTheme('dark')
    theme.setAccent('pine')
    theme.reset()
    expect(theme.theme).toBe('light')
    expect(theme.accent).toBe('terracotta')
    expect(document.documentElement.getAttribute('data-theme')).toBe('light')
  });

  it('localStorage 抛错时不影响主题生效', () => {
    const spy = vi.spyOn(window.localStorage, 'setItem').mockImplementation(() => {
      throw new Error('QuotaExceededError')
    });
    const theme = useThemeStore()
    expect(() => theme.setTheme('dark')).not.toThrow()
    expect(theme.theme).toBe('dark')
    expect(document.documentElement.getAttribute('data-theme')).toBe('dark')
    spy.mockRestore()
  });
});
