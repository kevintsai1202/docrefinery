import { lazy, Suspense } from 'react'
import { Navigate, Route, Routes, useSearchParams } from 'react-router'
import { AppShell } from '@/components/layout/AppShell'
import { AskPage } from '@/pages/AskPage'
import { ComingSoon } from '@/pages/ComingSoon'
import { ProjectsPage } from '@/pages/ProjectsPage'
import { ProjectWorkspace } from '@/pages/ProjectWorkspace'
import { Skeleton } from '@/components/ui/skeleton'
import { useQuery } from '@tanstack/react-query'
import { remembered, resolveProject } from '@/hooks/useCurrentProject'
import { getJson, type Project } from '@/lib/api'

/** 較重的頁面（圖表、3D）延後載入，首頁不必下載。 */
const QueryPage = lazy(() => import('@/features/query/QueryPage').then((m) => ({ default: m.QueryPage })))
const DocumentsPage = lazy(() => import('@/features/documents/DocumentsPage').then((m) => ({ default: m.DocumentsPage })))
const VectorSpacePage = lazy(() => import('@/features/vectors/VectorSpacePage').then((m) => ({ default: m.VectorSpacePage })))
const GraphPage = lazy(() => import('@/features/graph/GraphPage').then((m) => ({ default: m.GraphPage })))
const AuditPage = lazy(() => import('@/features/audit/AuditPage').then((m) => ({ default: m.AuditPage })))
const SettingsPage = lazy(() => import('@/features/settings/SettingsPage').then((m) => ({ default: m.SettingsPage })))

/** 延後載入時的骨架。 */
function Loading() {
  return <Skeleton className="mx-auto h-96 max-w-6xl rounded-2xl" />
}

/**
 * 舊網址（`/documents?project=X&doc=Y`）轉到專案工作區（`/projects/X/documents?doc=Y`），保留其他參數；
 * 沒帶專案時用目前專案（記住的或第一個），沒有任何專案才回專案列表。
 */
function LegacyRedirect({ tab }: { tab: string }) {
  const [params] = useSearchParams()
  // 只讀不寫：useCurrentProject 會改寫網址（補 ?project=），和這裡的轉址互相卡住
  const { data: projects, isPending } = useQuery({ queryKey: ['projects'], queryFn: () => getJson<Project[]>('/api/v1/projects') })
  if (isPending) return <Loading />
  // 沒帶 ?project= 時（例如左側導覽的圖譜、稽核）用記住的或第一個專案
  const project = resolveProject(projects ?? [], undefined, params.get('project'), remembered())
  if (!project) return <Navigate to="/projects" replace />
  const rest = new URLSearchParams(params)
  rest.delete('project')
  const q = rest.toString()
  return <Navigate to={`/projects/${encodeURIComponent(project)}/${tab}${q ? `?${q}` : ''}`} replace />
}

/** 路由：外框共用左側導覽；專案的文件、向量空間、查詢、圖譜、稽核在專案工作區內。 */
export default function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        {/* 詢問是主功能：首頁直接進詢問（未選專案時先選） */}
        <Route index element={<Navigate to="/ask" replace />} />
        <Route path="ask" element={<AskPage />} />
        <Route path="projects" element={<ProjectsPage />} />
        <Route path="projects/:id" element={<ProjectWorkspace />}>
          <Route index element={<Navigate to="documents" replace />} />
          <Route path="documents" element={<Suspense fallback={<Loading />}><DocumentsPage /></Suspense>} />
          <Route path="vectors" element={<Suspense fallback={<Loading />}><VectorSpacePage /></Suspense>} />
          <Route path="query" element={<Suspense fallback={<Loading />}><QueryPage /></Suspense>} />
          <Route path="graph" element={<Suspense fallback={<Loading />}><GraphPage /></Suspense>} />
          <Route path="audit" element={<Suspense fallback={<Loading />}><AuditPage /></Suspense>} />
        </Route>
        <Route path="documents" element={<LegacyRedirect tab="documents" />} />
        <Route path="vectors" element={<LegacyRedirect tab="vectors" />} />
        <Route path="query" element={<LegacyRedirect tab="query" />} />
        <Route path="graph" element={<LegacyRedirect tab="graph" />} />
        <Route path="audit" element={<LegacyRedirect tab="audit" />} />
        <Route path="settings" element={<Suspense fallback={<Loading />}><SettingsPage /></Suspense>} />
        <Route path="*" element={<ComingSoon title="找不到頁面" />} />
      </Route>
    </Routes>
  )
}
