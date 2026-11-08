import { useQuery } from '@tanstack/react-query'
import { motion } from 'framer-motion'
import { FolderKanban, Tag } from 'lucide-react'
import { EmptyState } from '@/components/common/EmptyState'
import { Skeleton } from '@/components/ui/skeleton'
import { getJson, type Project } from '@/lib/api'

/** 專案列表：卡片呈現名稱、領域與議題；載入時顯示骨架。 */
export function ProjectsPage() {
  const { data, isPending, error } = useQuery({
    queryKey: ['projects'],
    queryFn: () => getJson<Project[]>('/api/v1/projects'),
  })

  return (
    <div className="mx-auto max-w-6xl space-y-6">
      <header>
        <h1 className="text-2xl font-semibold tracking-tight">專案</h1>
        <p className="text-sm text-muted-foreground">每個專案有自己的文件、議題、表格種類與查詢。</p>
      </header>
      {isPending && (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {Array.from({ length: 6 }, (_, i) => (
            <Skeleton key={i} className="h-32 rounded-xl" />
          ))}
        </div>
      )}
      {error && <EmptyState title="載入失敗">{(error as Error).message}</EmptyState>}
      {data && data.length === 0 && <EmptyState icon={<FolderKanban />} title="還沒有專案" />}
      {data && data.length > 0 && (
        <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3" data-testid="project-list">
          {data.map((p, i) => (
            <motion.li
              key={p.id}
              initial={{ opacity: 0, y: 8 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ delay: Math.min(i, 12) * 0.03 }}
              className="rounded-xl border bg-card p-4 shadow-xs transition-shadow hover:shadow-md"
            >
              <div className="flex items-start justify-between gap-2">
                <h2 className="font-medium">{p.name}</h2>
                {p.domain && <span className="rounded-full bg-muted px-2 py-0.5 text-xs text-muted-foreground">{p.domain}</span>}
              </div>
              <p className="mt-1 text-xs text-muted-foreground">建立於 {new Date(p.createdAt).toLocaleDateString()}</p>
              {p.topics.length > 0 && (
                <div className="mt-3 flex flex-wrap gap-1.5">
                  {p.topics.slice(0, 6).map((t) => (
                    <span key={t.name} className="inline-flex items-center gap-1 rounded-md bg-primary/10 px-2 py-0.5 text-xs text-primary">
                      <Tag className="size-3" />
                      {t.name}
                    </span>
                  ))}
                  {p.topics.length > 6 && <span className="text-xs text-muted-foreground">＋{p.topics.length - 6}</span>}
                </div>
              )}
            </motion.li>
          ))}
        </ul>
      )}
    </div>
  )
}
