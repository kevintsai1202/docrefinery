import { useQuery } from '@tanstack/react-query'
import { useCallback, useEffect, useMemo } from 'react'
import { useLocation, useNavigate, useParams, useSearchParams } from 'react-router'
import { getJson, type Project } from '@/lib/api'

const KEY = 'docrefinery.project'

/** 記住的專案 id（localStorage；無法讀取時為 null）。 */
export function remembered(): string | null {
  try {
    return localStorage.getItem(KEY)
  } catch {
    return null
  }
}

function remember(id: string) {
  try {
    localStorage.setItem(KEY, id)
  } catch {
    // 無法記住時只影響這次瀏覽
  }
}

/**
 * 決定目前專案：路徑 `/projects/:id` 優先，其次網址 `?project=`、記住的選擇，最後是第一個有議題的專案。
 * 找不到對應的專案時回 null 以外的預設值（專案清單為空才回 null）。
 */
export function resolveProject(projects: Project[], routeId: string | undefined, queryId: string | null, rememberedId: string | null): string | null {
  for (const want of [routeId, queryId, rememberedId]) {
    if (want && projects.some((p) => p.id === want)) return want
  }
  return (projects.find((p) => p.topics.length > 0) ?? projects[0])?.id ?? null
}

/**
 * 目前的專案。在專案工作區內（`/projects/:id/...`）以路徑為準，切換專案時換掉路徑中的 id；
 * 其他頁面（例如設定）用 `?project=`，切換時同時更新網址與記憶，讓重新整理、分享連結都對得上。
 */
export function useCurrentProject() {
  const { id: routeId } = useParams()
  const [params, setParams] = useSearchParams()
  const navigate = useNavigate()
  const location = useLocation()
  const { data: projects = [], isPending } = useQuery({
    queryKey: ['projects'],
    queryFn: () => getJson<Project[]>('/api/v1/projects'),
  })
  const fromUrl = params.get('project')
  const id = useMemo(() => resolveProject(projects, routeId, fromUrl, remembered()), [projects, routeId, fromUrl])

  const setProject = useCallback(
    (next: string) => {
      remember(next)
      if (routeId) {
        // 工作區：換路徑中的專案，分頁不變（文件、查詢等的選取不帶過去）
        navigate(location.pathname.replace(`/projects/${routeId}`, `/projects/${next}`))
        return
      }
      setParams(
        (p) => {
          const n = new URLSearchParams(p)
          n.set('project', next)
          return n
        },
        { replace: true },
      )
    },
    [routeId, navigate, location.pathname, setParams],
  )

  // 進入工作區時記住；網址沒帶專案時補上，讓連結可分享
  useEffect(() => {
    if (routeId) {
      remember(routeId)
    } else if (id && !fromUrl) {
      setProject(id)
    }
  }, [routeId, id, fromUrl, setProject])

  return { projects, project: projects.find((p) => p.id === id) ?? null, setProject, isPending, inWorkspace: Boolean(routeId) }
}
