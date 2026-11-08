import { lazy, Suspense } from 'react'
import { Navigate, Route, Routes, useSearchParams } from 'react-router'
import { AppShell } from '@/components/layout/AppShell'
import { ComingSoon } from '@/pages/ComingSoon'
import { ProjectsPage } from '@/pages/ProjectsPage'
import { ProjectWorkspace } from '@/pages/ProjectWorkspace'
import { Skeleton } from '@/components/ui/skeleton'

/** 較重的頁面（圖表、3D）延後載入，首頁不必下載。 */
const QueryPage = lazy(() => import('@/features/query/QueryPage').then((m) => ({ default: m.QueryPage })))
const DocumentsPage = lazy(() => import('@/features/documents/DocumentsPage').then((m) => ({ default: m.DocumentsPage })))
const VectorSpacePage = lazy(() => import('@/features/vectors/VectorSpacePage').then((m) => ({ default: m.VectorSpacePage })))
const SettingsPage = lazy(() => import('@/features/settings/SettingsPage').then((m) => ({ default: m.SettingsPage })))

/** 延後載入時的骨架。 */
function Loading() {
  return <Skeleton className="mx-auto h-96 max-w-6xl rounded-2xl" />
}

/**
 * 舊網址（`/documents?project=X&doc=Y`）轉到專案工作區（`/projects/X/documents?doc=Y`），保留其他參數；
 * 沒帶專案時回專案列表。
 */
function LegacyRedirect({ tab }: { tab: string }) {
  const [params] = useSearchParams()
  const project = params.get('project')
  if (!project) return <Navigate to="/projects" replace />
  const rest = new URLSearchParams(params)
  rest.delete('project')
  const q = rest.toString()
  return <Navigate to={`/projects/${encodeURIComponent(project)}/${tab}${q ? `?${q}` : ''}`} replace />
}

/** 路由：外框共用左側導覽；專案的文件、向量空間、查詢在專案工作區內；尚未改版的頁面先連到舊版。 */
export default function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<Navigate to="/projects" replace />} />
        <Route path="projects" element={<ProjectsPage />} />
        <Route path="projects/:id" element={<ProjectWorkspace />}>
          <Route index element={<Navigate to="documents" replace />} />
          <Route path="documents" element={<Suspense fallback={<Loading />}><DocumentsPage /></Suspense>} />
          <Route path="vectors" element={<Suspense fallback={<Loading />}><VectorSpacePage /></Suspense>} />
          <Route path="query" element={<Suspense fallback={<Loading />}><QueryPage /></Suspense>} />
        </Route>
        <Route path="documents" element={<LegacyRedirect tab="documents" />} />
        <Route path="vectors" element={<LegacyRedirect tab="vectors" />} />
        <Route path="query" element={<LegacyRedirect tab="query" />} />
        <Route path="graph" element={<ComingSoon title="圖譜" legacy="/projects/graph.html" />} />
        <Route path="audit" element={<ComingSoon title="稽核" legacy="/projects/audit.html" />} />
        <Route path="settings" element={<Suspense fallback={<Loading />}><SettingsPage /></Suspense>} />
        <Route path="*" element={<ComingSoon title="找不到頁面" />} />
      </Route>
    </Routes>
  )
}
