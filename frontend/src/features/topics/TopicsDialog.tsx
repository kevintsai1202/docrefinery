import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Loader2, Sparkles, Tags } from 'lucide-react'
import { useState } from 'react'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { saveTopics, suggestTopics } from '@/lib/admin'
import type { Project, Topic } from '@/lib/api'
import { TopicsEditor } from './TopicsEditor'

/** 兩份議題清單是否相同（名稱、說明、順序）。 */
function same(a: Topic[], b: Topic[]): boolean {
  return a.length === b.length && a.every((t, i) => t.name === b[i].name && t.description === b[i].description)
}

/**
 * 工作區標頭的「議題」按鈕與對話框：編輯專案議題、請 AI 依領域與文件建議，按儲存才送出。
 * 議題內容改變時後端會把文件重新歸類、重做議題摘要。
 */
export function TopicsDialog({ project }: { project: Project }) {
  const client = useQueryClient()
  const [open, setOpen] = useState(false)
  const [draft, setDraft] = useState<Topic[]>(project.topics)
  const suggest = useMutation({ mutationFn: () => suggestTopics(project.id) })
  const save = useMutation({
    mutationFn: () => saveTopics(project.id, draft),
    onSuccess: async () => {
      await client.invalidateQueries({ queryKey: ['projects'] })
      setOpen(false)
    },
  })

  return (
    <>
      <button
        type="button"
        onClick={() => {
          setDraft(project.topics)
          suggest.reset()
          save.reset()
          setOpen(true)
        }}
        className="inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 text-xs text-muted-foreground hover:bg-muted"
      >
        <Tags className="size-3.5" />
        議題 {project.topics.length}
      </button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="sm:max-w-xl">
          <DialogHeader>
            <DialogTitle>專案議題</DialogTitle>
            <DialogDescription>文件內容會歸到這些議題，查詢與摘要依議題整理。議題改變後會重新歸類。</DialogDescription>
          </DialogHeader>
          <TopicsEditor topics={draft} onChange={setDraft} suggestions={suggest.data ?? []} />
          <div className="flex items-center gap-2">
            <Button type="button" variant="outline" size="sm" onClick={() => suggest.mutate()} disabled={suggest.isPending}>
              {suggest.isPending ? <Loader2 className="size-4 animate-spin" /> : <Sparkles className="size-4" />}
              AI 建議
            </Button>
            {suggest.isError && <span className="text-xs text-destructive">建議失敗：{suggest.error.message}</span>}
          </div>
          {save.isError && <p className="text-sm text-destructive">儲存失敗：{save.error.message}</p>}
          <DialogFooter>
            <Button type="button" variant="ghost" onClick={() => setOpen(false)}>
              取消
            </Button>
            <Button type="button" onClick={() => save.mutate()} disabled={save.isPending || same(draft, project.topics)}>
              儲存
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </>
  )
}
