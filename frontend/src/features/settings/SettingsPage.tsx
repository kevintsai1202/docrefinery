import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AnimatePresence, motion } from 'framer-motion'
import { Bot, Cpu, FileCog, Globe, KeyRound, Layers, RotateCcw, Search, Sparkles, Table2, Undo2 } from 'lucide-react'
import { type ComponentType, useMemo, useState } from 'react'
import { Input } from '@/components/ui/input'
import { Skeleton } from '@/components/ui/skeleton'
import { ToggleGroup, ToggleGroupItem } from '@/components/ui/toggle-group'
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip'
import { useCurrentProject } from '@/hooks/useCurrentProject'
import { resetSetting, saveSetting, type Setting, settings } from '@/lib/admin'
import { cn } from '@/lib/utils'
import { DomainsPanel } from './DomainsPanel'
import { SettingEditor } from './SettingEditor'
import { ByTypeEditor, StrategiesEditor } from './StrategyEditor'
import { TableRulesEditor } from './TableRulesEditor'

/** 用整列寬度的表單編輯的設定（JSON 結構，直接編太複雜）。 */
const WIDE = new Set(['retrieval.strategies', 'query.strategy-by-type'])

/** 依設定選編輯器：檢索策略與問題類型對應用表單，其他用一般編輯器。 */
function WideOrInline({ setting, all, onSave, busy }: { setting: Setting; all: Setting[]; onSave: (v: string) => void; busy?: boolean }) {
  const value = (key: string) => all.find((x) => x.key === key)?.value ?? '{}'
  if (setting.key === 'retrieval.strategies') {
    return <StrategiesEditor setting={setting} byTypeJson={value('query.strategy-by-type')} onSave={onSave} busy={busy} />
  }
  if (setting.key === 'query.strategy-by-type') {
    return <ByTypeEditor setting={setting} strategiesJson={value('retrieval.strategies')} onSave={onSave} busy={busy} />
  }
  if (setting.key.startsWith('table.rules.')) {
    return <TableRulesEditor setting={setting} onSave={onSave} busy={busy} />
  }
  return <SettingEditor setting={setting} onSave={onSave} busy={busy} />
}

/** 大分類：把後端的細分組併成幾類，左側導覽只顯示這幾類。 */
const CATEGORIES: { key: string; label: string; icon: ComponentType<{ className?: string }>; groups: string[] }[] = [
  { key: 'ingest', label: '文件處理', icon: FileCog, groups: ['上傳', '切塊', '背景處理'] },
  { key: 'digest', label: '摘要與歸類', icon: Sparkles, groups: ['章節與文件摘要', '報告×議題摘要', '議題歸類'] },
  { key: 'table', label: '表格與稽核', icon: Table2, groups: ['表格入庫', '表格資料查詢', '稽核'] },
  { key: 'search', label: '檢索與查詢', icon: Bot, groups: ['RAG 檢索', '檢索', '查詢 agent'] },
  { key: 'ai', label: 'AI 模型', icon: Cpu, groups: ['AI 呼叫'] },
]

/** 值的來源徽章。 */
const SOURCE: Record<string, { label: string; cls: string }> = {
  DEFAULT: { label: '預設', cls: 'bg-muted text-muted-foreground' },
  GLOBAL: { label: '已調整', cls: 'bg-primary/10 text-primary' },
  PROJECT: { label: '專案覆寫', cls: 'bg-amber-500/15 text-amber-700 dark:text-amber-400' },
}

/** 剛儲存的變更（提供復原）。 */
interface Saved {
  key: string
  label: string
  previous: string
}

/**
 * 設定：左側大分類、右側依細分組列出卡片；值直接在列上修改（開關、下拉、滑桿即時儲存；數字文字雙擊編輯）。
 * 上方可切換「全域／目前專案」範圍，專案覆寫以徽章標示並可一鍵還原；儲存後短暫提供「復原」。
 */
export function SettingsPage() {
  const { project } = useCurrentProject()
  const [scope, setScope] = useState<'global' | 'project'>('global')
  const [cat, setCat] = useState(CATEGORIES[0].key)
  const [q, setQ] = useState('')
  const [saved, setSaved] = useState<Saved | null>(null)
  const [error, setError] = useState<string | null>(null)
  const projectId = scope === 'project' ? (project?.id ?? null) : null
  const qc = useQueryClient()
  const key = ['settings', projectId]
  const { data, isPending } = useQuery({ queryKey: key, queryFn: () => settings(projectId) })

  const save = useMutation({
    mutationFn: (v: { s: Setting; value: string }) => saveSetting(v.s.key, v.value, projectId),
    onSuccess: (list, v) => {
      qc.setQueryData(key, (old: typeof data) => (old ? { ...old, settings: list } : old))
      setSaved({ key: v.s.key, label: v.s.label, previous: v.s.value })
      setError(null)
      window.setTimeout(() => setSaved((s) => (s?.key === v.s.key ? null : s)), 5000)
    },
    onError: (e) => setError((e as Error).message),
  })
  const reset = useMutation({
    mutationFn: (s: Setting) => resetSetting(s.key, projectId),
    onSuccess: (list) => qc.setQueryData(key, (old: typeof data) => (old ? { ...old, settings: list } : old)),
  })

  const all = data?.settings ?? []
  const shown = useMemo(() => {
    const term = q.trim()
    if (term) return all.filter((s) => `${s.label}${s.description}${s.key}`.includes(term))
    const groups = CATEGORIES.find((c) => c.key === cat)?.groups ?? []
    const known = new Set(CATEGORIES.flatMap((c) => c.groups))
    return all.filter((s) => groups.includes(s.group) || (cat === 'ai' && !known.has(s.group)))
  }, [all, cat, q])
  const byGroup = useMemo(() => {
    const m = new Map<string, Setting[]>()
    shown.forEach((s) => m.set(s.group, [...(m.get(s.group) ?? []), s]))
    return [...m.entries()]
  }, [shown])
  const changed = (c: (typeof CATEGORIES)[number]) => all.filter((s) => c.groups.includes(s.group) && s.source !== 'DEFAULT').length

  return (
    <div className="mx-auto max-w-6xl space-y-6">
      <header className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">設定</h1>
          <p className="text-sm text-muted-foreground">改了立即生效，不需要按儲存。數字與文字雙擊編輯。</p>
        </div>
        <div className="flex items-center gap-3">
          <div className="relative">
            <Search className="absolute top-2.5 left-2.5 size-4 text-muted-foreground" />
            <Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="搜尋設定…" className="w-56 pl-8" aria-label="搜尋設定" />
          </div>
          <ToggleGroup type="single" value={scope} onValueChange={(v) => v && setScope(v as 'global' | 'project')} variant="outline" aria-label="範圍">
            <ToggleGroupItem value="global">全域</ToggleGroupItem>
            <ToggleGroupItem value="project" disabled={!project}>
              {project ? `專案：${project.name}` : '專案'}
            </ToggleGroupItem>
          </ToggleGroup>
        </div>
      </header>

      <div className="grid gap-6 md:grid-cols-[13rem_minmax(0,1fr)]">
        <nav className="flex gap-1 overflow-x-auto md:flex-col" aria-label="設定分類">
          {CATEGORIES.map((c) => {
            const Icon = c.icon
            const n = changed(c)
            return (
              <button
                key={c.key}
                type="button"
                onClick={() => {
                  setCat(c.key)
                  setQ('')
                }}
                className={cn('flex items-center gap-2 rounded-lg px-3 py-2 text-sm whitespace-nowrap hover:bg-muted', cat === c.key && !q && 'bg-muted font-medium')}
              >
                <Icon className="size-4 text-muted-foreground" />
                {c.label}
                {n > 0 && <span className="ml-auto rounded-full bg-primary/15 px-1.5 text-[10px] text-primary">{n}</span>}
              </button>
            )
          })}
          <button type="button" onClick={() => { setCat('domains'); setQ('') }} className={cn('flex items-center gap-2 rounded-lg px-3 py-2 text-sm whitespace-nowrap hover:bg-muted', cat === 'domains' && !q && 'bg-muted font-medium')}>
            <Globe className="size-4 text-muted-foreground" />
            領域
          </button>
          {data?.readOnly && (
            <button type="button" onClick={() => { setCat('readonly'); setQ('') }} className={cn('flex items-center gap-2 rounded-lg px-3 py-2 text-sm hover:bg-muted', cat === 'readonly' && 'bg-muted font-medium')}>
              <KeyRound className="size-4 text-muted-foreground" />
              金鑰與模型
            </button>
          )}
        </nav>

        <div className="min-w-0 space-y-6">
          {isPending && <Skeleton className="h-96 rounded-2xl" />}
          {error && <p className="rounded-lg bg-destructive/10 px-3 py-2 text-sm text-destructive">{error}</p>}
          {cat === 'domains' && !q ? (
            <DomainsPanel />
          ) : cat === 'readonly' && !q ? (
            <section className="rounded-2xl border bg-card">
              {data?.readOnly.map((r, i) => (
                <div key={i} className="flex flex-wrap items-center gap-3 border-t px-4 py-3 first:border-t-0">
                  <div className="min-w-48 flex-1">
                    <p className="text-sm font-medium">{r.label}</p>
                    <p className="text-xs text-muted-foreground">{r.group}</p>
                  </div>
                  <span className="font-mono text-sm">{r.value}</span>
                  {r.note && <span className="text-xs text-muted-foreground">{r.note}</span>}
                </div>
              ))}
            </section>
          ) : (
            byGroup.map(([group, list]) => (
              <motion.section key={group} initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} className="space-y-2">
                <h2 className="flex items-center gap-2 text-sm font-semibold text-muted-foreground">
                  <Layers className="size-4" /> {group}
                </h2>
                <div className="divide-y rounded-2xl border bg-card">
                  {list.map((s) => (
                    <div key={s.key} className={cn('flex flex-col gap-2 px-4 py-3', !WIDE.has(s.key) && !s.key.startsWith('table.rules.') && 'sm:flex-row sm:items-center')}>
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-2">
                          <p className="text-sm font-medium">{s.label}</p>
                          <span className={cn('rounded px-1.5 py-0.5 text-[10px]', SOURCE[s.source]?.cls)}>{SOURCE[s.source]?.label ?? s.source}</span>
                        </div>
                        <p className="mt-0.5 text-xs text-muted-foreground">{s.description}</p>
                      </div>
                      <div className={cn('flex items-center gap-2', WIDE.has(s.key) ? 'w-full items-start' : 'shrink-0')}>
                        {scope === 'project' && !s.projectOverridable ? (
                          <span className="text-xs text-muted-foreground">只能全域設定</span>
                        ) : (
                          <WideOrInline setting={s} all={all} busy={save.isPending} onSave={(value) => save.mutate({ s, value })} />
                        )}
                        {s.source !== 'DEFAULT' && (
                          <Tooltip>
                            <TooltipTrigger asChild>
                              <button type="button" onClick={() => reset.mutate(s)} className="rounded p-1 text-muted-foreground hover:bg-muted hover:text-foreground" aria-label={`還原 ${s.label}`}>
                                <RotateCcw className="size-4" />
                              </button>
                            </TooltipTrigger>
                            <TooltipContent>{scope === 'project' ? '取消專案覆寫，改用全域值' : `還原為預設值 ${s.defaultValue}`}</TooltipContent>
                          </Tooltip>
                        )}
                      </div>
                    </div>
                  ))}
                </div>
              </motion.section>
            ))
          )}
          {!isPending && cat !== 'readonly' && byGroup.length === 0 && <p className="text-sm text-muted-foreground">沒有符合的設定。</p>}
        </div>
      </div>

      <AnimatePresence>
        {saved && (
          <motion.div
            initial={{ opacity: 0, y: 20 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: 20 }}
            role="status"
            className="fixed right-6 bottom-6 flex items-center gap-3 rounded-xl border bg-popover px-4 py-3 text-sm shadow-lg"
          >
            已儲存「{saved.label}」
            <button
              type="button"
              onClick={() => {
                const s = all.find((x) => x.key === saved.key)
                if (s) save.mutate({ s, value: saved.previous })
                setSaved(null)
              }}
              className="inline-flex items-center gap-1 text-primary hover:underline"
            >
              <Undo2 className="size-3.5" /> 復原
            </button>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  )
}
