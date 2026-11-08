import { useCallback, useEffect, useState } from 'react'

/** 主題：淺色、深色、跟隨系統。 */
export type Theme = 'light' | 'dark' | 'system'

const KEY = 'docrefinery.theme'

/** 讀取記住的主題；瀏覽器不允許存取 localStorage 時當作跟隨系統。 */
function stored(): Theme {
  try {
    const v = localStorage.getItem(KEY)
    return v === 'light' || v === 'dark' ? v : 'system'
  } catch {
    return 'system'
  }
}

/** 深淺色主題：在 <html> 加上或移除 `dark` class，選擇記在 localStorage。 */
export function useTheme() {
  const [theme, setThemeState] = useState<Theme>(stored)

  useEffect(() => {
    const media = window.matchMedia('(prefers-color-scheme: dark)')
    const apply = () => {
      const dark = theme === 'dark' || (theme === 'system' && media.matches)
      document.documentElement.classList.toggle('dark', dark)
    }
    apply()
    media.addEventListener('change', apply)
    return () => media.removeEventListener('change', apply)
  }, [theme])

  const setTheme = useCallback((t: Theme) => {
    setThemeState(t)
    try {
      localStorage.setItem(KEY, t)
    } catch {
      // 無法記住時只影響這次瀏覽
    }
  }, [])

  return { theme, setTheme }
}
