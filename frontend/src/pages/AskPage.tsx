import { useQuery } from '@tanstack/react-query'
import { FolderKanban, MessageSquareText } from 'lucide-react'
import { lazy, Suspense } from 'react'
import { useSearchParams } from 'react-router'
import { Skeleton } from '@/components/ui/skeleton'
import { getJson, type Project } from '@/lib/api'

const QueryPage = lazy(() => import('@/features/query/QueryPage').then((m) => ({ default: m.QueryPage })))

/**
 * 依專案議題產生範例問題（點了就帶入輸入框）：每個議題一句，最多 4 句；沒有議題時給一句通用問題。
 */
export function exampleQuestions(topics: { name: string }[]): string[] {
  if (topics.length === 0) return ['這些文件的重點是什麼？']
  return topics.slice(0, 4).map((t) => `${t.name}有哪些重點數據？`)
}

/** 選專案：列出專案卡片，選了就在網址帶上 ?project=（之後才能詢問）。 */
export function ProjectPicker() {
  const [, setParams] = useSearchParams()
  const { data: projects, isPending } = useQuery({ queryKey: ['projects'], queryFn: () => getJson<Project[]>('/api/v1/projects') })
  return (
    <section className="mx-auto max-w-4xl space-y-5" aria-label="選擇專案">
      <header className="space-y-1">
        <h1 className="flex items-center gap-2 text-2xl font-semibold tracking-tight">
          <MessageSquareText className="size-6 text-primary" /> 詢問
        </h1>
        <p className="text-base font-medium">先選擇要詢問的專案</p>
        <p className="text-sm text-muted-foreground">詢問只會在選定專案的文件裡找答案；選好後可以隨時從上方切換專案。</p>
      </header>
      {isPending ? (
        <Skeleton className="h-32 rounded-2xl" />
      ) : (
        <ul className="grid gap-3 sm:grid-cols-2">
          {(projects ?? []).map((p) => (
            <li key={p.id}>
              <button
                type="button"
                onClick={() => setParams({ project: p.id })}
                className="flex w-full items-start gap-3 rounded-2xl border bg-card p-4 text-left shadow-xs transition hover:border-primary/50 hover:shadow-md focus-visible:ring-2 focus-visible:ring-ring outline-none"
              >
                <FolderKanban className="mt-0.5 size-5 shrink-0 text-primary" />
                <span className="min-w-0">
                  <span className="block truncate font-medium">{p.name}</span>
                  <span className="text-xs text-muted-foreground">
                    {p.domain ?? '未設定領域'}・議題 {p.topics.length}
                  </span>
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

/**
 * 詢問（主功能，`/ask`）：網址沒帶專案時先選專案；帶了就是查詢頁（流水線、圖文報告）。
 * 專案工作區的「查詢」分頁也是同一個查詢頁。
 */
export function AskPage() {
  const [params] = useSearchParams()
  if (!params.get('project')) return <ProjectPicker />
  return (
    <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
      <QueryPage />
    </Suspense>
  )
}
