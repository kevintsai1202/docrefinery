import type { Spec } from '@json-render/core'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertTriangle, Layers, Loader2, Plus, RotateCcw } from 'lucide-react'
import { type ReactNode, useState } from 'react'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { FREE_TEMPLATE, listRenditions, type Rendition, type RenditionItem, reportTemplates, requestRenditions } from '@/lib/query'
import { cn } from '@/lib/utils'

/** 範本清單（內建＋專案；最前面是自由版型）。 */
export function useTemplates(projectId: string | null) {
  const { data } = useQuery({ queryKey: ['report-templates', projectId], queryFn: () => reportTemplates(projectId), staleTime: 60_000 })
  return [FREE_TEMPLATE, ...(data ?? [])]
}

/**
 * 範本勾選（可複選）。disabled：這個查詢已經有的，不能再勾。
 */
export function TemplatePicker({ projectId, selected, onChange, disabled = [] }: {
  projectId: string | null
  selected: string[]
  onChange: (keys: string[]) => void
  disabled?: string[]
}) {
  const templates = useTemplates(projectId)
  return (
    <div className="grid gap-2 sm:grid-cols-2" role="group" aria-label="範本">
      {templates.map((t) => {
        const off = disabled.includes(t.key)
        const on = selected.includes(t.key)
        return (
          <label
            key={t.key}
            className={cn('flex cursor-pointer items-start gap-2 rounded-lg border p-2.5 text-sm hover:bg-muted/50', on && 'border-primary bg-primary/5', off && 'cursor-not-allowed opacity-50')}
          >
            <input
              type="checkbox"
              className="mt-0.5 accent-[var(--color-primary)]"
              checked={on || off}
              disabled={off}
              onChange={(e) => onChange(e.target.checked ? [...selected, t.key] : selected.filter((k) => k !== t.key))}
            />
            <span className="min-w-0">
              <span className="font-medium">{t.name}</span>
              {off && <span className="ml-1 text-xs text-muted-foreground">（已產生）</span>}
              {t.description && <span className="block text-xs text-muted-foreground">{t.description}</span>}
            </span>
          </label>
        )
      })}
    </div>
  )
}

/** 勾選的範本 → 產出請求（目前只有網頁報告）。 */
export const toItems = (keys: string[]): RenditionItem[] => keys.map((template) => ({ kind: 'REPORT', template }))

/** 狀態標示。 */
function Status({ r }: { r: Rendition }) {
  if (r.status === 'QUEUED' || r.status === 'RUNNING') return <Loader2 className="size-3.5 animate-spin" aria-label={r.status === 'QUEUED' ? '排隊中' : '產生中'} />
  if (r.status === 'FAILED') return <AlertTriangle className="size-3.5 text-destructive" aria-label="失敗" />
  return null
}

/**
 * 結果的各份產出：「自動」（查詢時自動挑範本的那份）＋加產的各份，用分頁切換；「加產一份」可複選其他範本。
 * 排隊或產生中時每 3 秒更新。children 拿到目前分頁的版面（null＝還沒好或失敗，由這裡顯示狀態）。
 */
export function RenditionTabs({ runId, projectId, auto, autoName, children }: {
  runId: string
  projectId: string | null
  /** 查詢自動產的版面（outcome.report） */
  auto: Spec | null
  /** 自動那份用的範本名稱 */
  autoName: string | null
  children: (spec: Spec | null) => ReactNode
}) {
  const qc = useQueryClient()
  const templates = useTemplates(projectId)
  const [tab, setTab] = useState<string>('auto')
  const [open, setOpen] = useState(false)
  const [picked, setPicked] = useState<string[]>([])
  const { data: list = [] } = useQuery({
    queryKey: ['renditions', runId],
    queryFn: () => listRenditions(runId),
    refetchInterval: (q) => ((q.state.data ?? []).some((r) => r.status === 'QUEUED' || r.status === 'RUNNING') ? 3000 : false),
  })
  const add = useMutation({
    mutationFn: (v: { items: RenditionItem[]; regenerate?: boolean }) => requestRenditions(runId, v.items, v.regenerate),
    onSuccess: (rows, v) => {
      qc.setQueryData(['renditions', runId], rows)
      setOpen(false)
      setPicked([])
      // 切到第一份新加的
      const first = rows.find((r) => r.template === v.items[0]?.template)
      if (first) setTab(first.id)
    },
  })
  const nameOf = (key: string) => templates.find((t) => t.key === key)?.name ?? key
  const current = list.find((r) => r.id === tab)

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-1.5 border-b pb-2" role="tablist" aria-label="產出">
        <Layers className="mr-1 size-4 text-muted-foreground" />
        <TabButton active={tab === 'auto'} onClick={() => setTab('auto')}>
          自動{autoName ? `：${autoName}` : ''}
        </TabButton>
        {list.map((r) => (
          <TabButton key={r.id} active={tab === r.id} onClick={() => setTab(r.id)}>
            {nameOf(r.template)} <Status r={r} />
          </TabButton>
        ))}
        <Button type="button" variant="ghost" size="sm" className="ml-auto" onClick={() => setOpen(true)}>
          <Plus /> 加產一份
        </Button>
      </div>

      {tab === 'auto' || !current ? (
        children(auto)
      ) : current.status === 'DONE' ? (
        <>
          {children(current.spec)}
          {current.note && <p className="text-xs text-muted-foreground">驗證說明：{current.note}</p>}
        </>
      ) : current.status === 'FAILED' ? (
        <div className="space-y-3 rounded-xl border border-destructive/30 bg-destructive/5 p-4 text-sm">
          <p>「{nameOf(current.template)}」沒有產生成功：{current.note ?? '原因不明'}</p>
          <Button type="button" size="sm" variant="outline" disabled={add.isPending} onClick={() => add.mutate({ items: [{ kind: 'REPORT', template: current.template }], regenerate: true })}>
            <RotateCcw /> 重新產生
          </Button>
        </div>
      ) : (
        <div className="flex items-center gap-2 rounded-xl border border-dashed p-8 text-sm text-muted-foreground">
          <Loader2 className="size-4 animate-spin" />
          {current.status === 'QUEUED' ? '排隊中，等前面的產生完…' : `正在照「${nameOf(current.template)}」重新排版…`}
        </div>
      )}

      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="max-h-[90vh] overflow-y-auto sm:max-w-2xl" aria-label="加產一份">
          <DialogHeader>
            <DialogTitle>加產一份</DialogTitle>
            <DialogDescription>用同一份回答與資料，照其他範本重新排版（可複選，會在背景逐一產生）。</DialogDescription>
          </DialogHeader>
          <TemplatePicker projectId={projectId} selected={picked} onChange={setPicked} disabled={list.map((r) => r.template)} />
          {add.error && <p className="text-sm text-destructive">{(add.error as Error).message}</p>}
          <DialogFooter>
            <Button variant="ghost" onClick={() => setOpen(false)}>取消</Button>
            <Button disabled={picked.length === 0 || add.isPending} onClick={() => add.mutate({ items: toItems(picked) })}>
              產生 {picked.length > 0 ? `${picked.length} 份` : ''}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  )
}

function TabButton({ active, onClick, children }: { active: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button
      type="button"
      role="tab"
      aria-selected={active}
      onClick={onClick}
      className={cn('inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-sm', active ? 'bg-primary text-primary-foreground' : 'text-muted-foreground hover:bg-muted')}
    >
      {children}
    </button>
  )
}
