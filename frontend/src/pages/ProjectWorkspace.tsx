import { ArrowLeft, Boxes, FileText, MessagesSquare, Network, ShieldCheck } from 'lucide-react'
import { Link, NavLink, Navigate, Outlet, useParams } from 'react-router'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Skeleton } from '@/components/ui/skeleton'
import { useCurrentProject } from '@/hooks/useCurrentProject'
import { cn } from '@/lib/utils'
import { TopicsDialog } from '@/features/topics/TopicsDialog'

/** 工作區的分頁。 */
const TABS = [
  { to: 'documents', label: '文件', icon: FileText },
  { to: 'vectors', label: '向量空間', icon: Boxes },
  { to: 'query', label: '查詢', icon: MessagesSquare },
  { to: 'graph', label: '圖譜', icon: Network },
  { to: 'audit', label: '稽核', icon: ShieldCheck },
] as const

/**
 * 專案工作區（`/projects/:id/...`）：標頭顯示專案名稱與切換選單，下方分頁（文件、向量空間、查詢、圖譜、稽核）。
 * 各分頁沿用 useCurrentProject，從路徑取得專案。
 */
export function ProjectWorkspace() {
  const { id } = useParams()
  const { projects, project, setProject, isPending } = useCurrentProject()

  if (isPending) return <Skeleton className="mx-auto h-24 max-w-7xl rounded-2xl" />
  if (!projects.some((p) => p.id === id)) return <Navigate to="/projects" replace />

  return (
    <div className="space-y-6">
      <header className="mx-auto max-w-7xl space-y-4">
        <div className="flex flex-wrap items-center gap-3">
          <Link to="/projects" className="rounded-lg p-1.5 text-muted-foreground hover:bg-muted" aria-label="回專案列表">
            <ArrowLeft className="size-4" />
          </Link>
          <Select value={project?.id ?? ''} onValueChange={setProject}>
            <SelectTrigger className="h-auto border-0 px-1 text-xl font-semibold shadow-none" aria-label="切換專案">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {projects.map((p) => (
                <SelectItem key={p.id} value={p.id}>
                  {p.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
          {project?.domain && <span className="rounded-full bg-muted px-2 py-0.5 text-xs text-muted-foreground">{project.domain}</span>}
          {project && <TopicsDialog key={project.id} project={project} />}
        </div>
        <nav className="flex gap-1 border-b" aria-label="專案分頁">
          {TABS.map(({ to, label, icon: Icon }) => (
            <NavLink
              key={to}
              to={to}
              className={({ isActive }) =>
                cn(
                  '-mb-px flex items-center gap-1.5 border-b-2 border-transparent px-3 py-2 text-sm text-muted-foreground transition-colors hover:text-foreground',
                  isActive && 'border-primary font-medium text-foreground',
                )
              }
            >
              <Icon className="size-4" />
              {label}
            </NavLink>
          ))}
        </nav>
      </header>
      <Outlet />
    </div>
  )
}
