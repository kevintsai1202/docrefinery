import { Activity, FolderKanban, MessagesSquare, Moon, Network, Settings, ShieldCheck, Sun, SunMoon } from 'lucide-react'
import { NavLink, Outlet } from 'react-router'
import { type Theme, useTheme } from '@/hooks/useTheme'
import { cn } from '@/lib/utils'

/** 左側導覽的項目。 */
const NAV = [
  { to: '/projects', label: '專案', icon: FolderKanban },
  { to: '/documents', label: '上傳與進度', icon: Activity },
  { to: '/query', label: '查詢', icon: MessagesSquare },
  { to: '/graph', label: '圖譜', icon: Network },
  { to: '/audit', label: '稽核', icon: ShieldCheck },
  { to: '/settings', label: '設定', icon: Settings },
] as const

/** 主題切換的循環順序與圖示。 */
const NEXT_THEME: Record<Theme, Theme> = { system: 'light', light: 'dark', dark: 'system' }
const THEME_ICON = { system: SunMoon, light: Sun, dark: Moon }
const THEME_LABEL = { system: '跟隨系統', light: '淺色', dark: '深色' }

/** 應用外框：左側導覽（窄螢幕收成上方橫列）、右側內容。 */
export function AppShell() {
  const { theme, setTheme } = useTheme()
  const ThemeIcon = THEME_ICON[theme]
  return (
    <div className="flex min-h-svh flex-col bg-background text-foreground md:flex-row">
      <aside className="flex shrink-0 items-center gap-1 border-b bg-sidebar px-3 py-2 md:w-56 md:flex-col md:items-stretch md:border-r md:border-b-0 md:px-3 md:py-4">
        <div className="mr-2 flex items-center gap-2 px-2 md:mr-0 md:mb-6">
          <span className="flex size-8 items-center justify-center rounded-lg bg-primary font-bold text-primary-foreground">煉</span>
          <span className="hidden font-semibold md:inline">文煉 Docrefinery</span>
        </div>
        <nav className="flex flex-1 gap-1 overflow-x-auto md:flex-col" aria-label="主要導覽">
          {NAV.map(({ to, label, icon: Icon }) => (
            <NavLink
              key={to}
              to={to}
              className={({ isActive }) =>
                cn(
                  'flex items-center gap-2 rounded-lg px-3 py-2 text-sm whitespace-nowrap text-sidebar-foreground/80 transition-colors hover:bg-sidebar-accent hover:text-sidebar-accent-foreground',
                  isActive && 'bg-sidebar-accent font-medium text-sidebar-accent-foreground',
                )
              }
            >
              <Icon className="size-4" />
              <span>{label}</span>
            </NavLink>
          ))}
        </nav>
        <button
          type="button"
          onClick={() => setTheme(NEXT_THEME[theme])}
          className="flex items-center gap-2 rounded-lg px-3 py-2 text-sm text-muted-foreground hover:bg-sidebar-accent"
          title={`主題：${THEME_LABEL[theme]}`}
        >
          <ThemeIcon className="size-4" />
          <span className="hidden md:inline">{THEME_LABEL[theme]}</span>
        </button>
      </aside>
      <main className="min-w-0 flex-1 p-4 md:p-8">
        <Outlet />
      </main>
    </div>
  )
}
