import { Navigate, Route, Routes } from 'react-router'
import { AppShell } from '@/components/layout/AppShell'
import { ComingSoon } from '@/pages/ComingSoon'
import { ProjectsPage } from '@/pages/ProjectsPage'

/** 路由：外框共用左側導覽；尚未改版的頁面先連到舊版。 */
export default function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<Navigate to="/projects" replace />} />
        <Route path="projects" element={<ProjectsPage />} />
        <Route path="documents" element={<ComingSoon title="上傳與進度" legacy="/projects/progress.html" />} />
        <Route path="query" element={<ComingSoon title="查詢" legacy="/projects/query.html" />} />
        <Route path="graph" element={<ComingSoon title="圖譜" legacy="/projects/index.html" />} />
        <Route path="audit" element={<ComingSoon title="稽核" legacy="/projects/index.html" />} />
        <Route path="settings" element={<ComingSoon title="設定" legacy="/settings/index.html" />} />
        <Route path="*" element={<ComingSoon title="找不到頁面" />} />
      </Route>
    </Routes>
  )
}
