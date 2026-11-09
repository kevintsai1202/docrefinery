import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { motion } from 'framer-motion'
import { FolderKanban, Plus, Tag } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { EmptyState } from '@/components/common/EmptyState'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Skeleton } from '@/components/ui/skeleton'
import { createProject, domains, saveTopics } from '@/lib/admin'
import { getJson, type Project, type Topic } from '@/lib/api'
import { TopicsEditor } from '@/features/topics/TopicsEditor'

/** 專案列表：卡片呈現名稱、領域與議題，點了進入專案工作區；右上角新增專案。 */
export function ProjectsPage() {
  const { data, isPending, error } = useQuery({
    queryKey: ['projects'],
    queryFn: () => getJson<Project[]>('/api/v1/projects'),
  })
  const [creating, setCreating] = useState(false)

  return (
    <div className="mx-auto max-w-6xl space-y-6">
      <header className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">專案</h1>
          <p className="text-sm text-muted-foreground">每個專案有自己的文件、向量空間與查詢；點專案進入，直接上傳文件。</p>
        </div>
        <Button onClick={() => setCreating(true)}>
          <Plus className="size-4" /> 新增專案
        </Button>
      </header>
      {isPending && (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {Array.from({ length: 6 }, (_, i) => (
            <Skeleton key={i} className="h-32 rounded-xl" />
          ))}
        </div>
      )}
      {error && <EmptyState title="載入失敗">{(error as Error).message}</EmptyState>}
      {data && data.length === 0 && (
        <EmptyState icon={<FolderKanban />} title="還沒有專案">
          按右上角「新增專案」建立第一個專案。
        </EmptyState>
      )}
      {data && data.length > 0 && (
        <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3" data-testid="project-list">
          {data.map((p, i) => (
            <motion.li key={p.id} initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: Math.min(i, 12) * 0.03 }}>
              <Link
                to={`/projects/${p.id}/documents`}
                className="block h-full rounded-xl border bg-card p-4 shadow-xs transition-all hover:-translate-y-0.5 hover:border-primary/40 hover:shadow-md"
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
              </Link>
            </motion.li>
          ))}
        </ul>
      )}
      <CreateProjectDialog open={creating} onOpenChange={setCreating} />
    </div>
  )
}

/**
 * 新增專案：名稱＋領域（領域決定預設議題與表格種類）＋議題（選領域後帶入預設議題，可增刪），
 * 建立後儲存議題並直接進入工作區上傳文件。
 */
export function CreateProjectDialog({ open, onOpenChange, initialDomain = '' }: { open: boolean; onOpenChange: (o: boolean) => void; initialDomain?: string }) {
  const [name, setName] = useState('')
  const [domain, setDomain] = useState<string>(initialDomain)
  /** 要建立的議題；null＝還沒動過，跟著領域預設。 */
  const [picked, setPicked] = useState<Topic[] | null>(null)
  const qc = useQueryClient()
  const navigate = useNavigate()
  const list = useQuery({ queryKey: ['domains'], queryFn: domains, enabled: open })
  /** 領域預設議題（當作建議與初始值）。 */
  const seeds: Topic[] = (list.data?.find((d) => d.id === domain)?.seedTopics ?? []).map((t) => ({ ...t, source: 'USER' }))
  const topics = picked ?? seeds
  const create = useMutation({
    mutationFn: async () => {
      const p = await createProject(name.trim(), domain || null)
      // 議題分開存：建立專案的 API 只收名稱與領域
      if (topics.length) await saveTopics(p.id, topics)
      return p
    },
    onSuccess: async (p) => {
      await qc.invalidateQueries({ queryKey: ['projects'] })
      onOpenChange(false)
      setName('')
      setPicked(null)
      navigate(`/projects/${p.id}/documents`)
    },
  })
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>新增專案</DialogTitle>
          <DialogDescription>領域決定預設議題與表格種類，建立後可在設定調整。</DialogDescription>
        </DialogHeader>
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault()
            if (name.trim()) create.mutate()
          }}
        >
          <label className="block space-y-1.5 text-sm">
            <span className="font-medium">名稱</span>
            <Input value={name} onChange={(e) => setName(e.target.value)} placeholder="例如：113 年勞動統計" autoFocus aria-label="專案名稱" />
          </label>
          <div className="space-y-1.5 text-sm">
            <span className="font-medium">領域</span>
            <Select
              value={domain}
              onValueChange={(v) => {
                setDomain(v)
                setPicked(null)
              }}
            >
              <SelectTrigger className="w-full" aria-label="領域">
                <SelectValue placeholder="選擇領域" />
              </SelectTrigger>
              <SelectContent>
                {list.data?.map((d) => (
                  <SelectItem key={d.id} value={d.id}>
                    {d.name}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
            {list.data?.find((d) => d.id === domain)?.description && (
              <p className="text-xs text-muted-foreground">{list.data.find((d) => d.id === domain)!.description}</p>
            )}
          </div>
          <div className="space-y-1.5 text-sm">
            <span className="font-medium">議題</span>
            <p className="text-xs text-muted-foreground">文件內容會歸到這些議題，查詢與摘要依議題整理；建立後可在工作區調整。</p>
            <TopicsEditor topics={topics} onChange={setPicked} suggestions={seeds} />
          </div>
          {create.error && <p className="text-sm text-destructive">{(create.error as Error).message}</p>}
          <DialogFooter>
            <Button type="button" variant="ghost" onClick={() => onOpenChange(false)}>
              取消
            </Button>
            <Button type="submit" disabled={!name.trim() || create.isPending}>
              建立並上傳文件
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}
