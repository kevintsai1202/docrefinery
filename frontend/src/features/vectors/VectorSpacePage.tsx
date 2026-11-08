import { useQuery } from '@tanstack/react-query'
import { motion } from 'framer-motion'
import { Boxes, Search, X, ZoomIn } from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { EmptyState } from '@/components/common/EmptyState'
import { ProjectSelect } from '@/components/layout/ProjectSelect'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Skeleton } from '@/components/ui/skeleton'
import { useCurrentProject } from '@/hooks/useCurrentProject'
import { KindIcon } from '@/features/query/StageDetail'
import { neighbors, type VectorPoint, vectorSpace } from '@/lib/admin'
import { cn } from '@/lib/utils'
import { ChunkById } from '@/features/documents/ChunkBrowser'
import { DOC_COLORS, VectorScene } from './VectorScene'

/** 連結來源種類的中文。 */
const FROM_LABEL: Record<string, string> = { TABLE: '表格', IMAGE: '圖片', TEXT: '文字段落', CHUNK: '引用', FACTS: '表格數值' }

/** 目前是否深色模式。 */
function useDark(): boolean {
  const [dark, setDark] = useState(() => document.documentElement.classList.contains('dark'))
  useEffect(() => {
    const ob = new MutationObserver(() => setDark(document.documentElement.classList.contains('dark')))
    ob.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] })
    return () => ob.disconnect()
  }, [])
  return dark
}

/**
 * 向量空間：專案所有切塊的 3D 分布（UMAP 降維，同主題會聚在一起，依文件上色）。
 * 點一顆球（或從搜尋、近鄰清單點選）在右側看它的內容與真正最相近的切塊（原始向量的餘弦相似度）並連線。
 * `?doc=` 聚焦一份文件（其他文件變淡，座標不變）；網址 `?chunk=`、`?doc=` 可分享。
 */
export function VectorSpacePage() {
  const { project } = useCurrentProject()
  const [params, setParams] = useSearchParams()
  const selected = params.get('chunk')
  /** 聚焦的文件（`?doc=`，從文件頁的「向量」按鈕進來）。 */
  const focusDoc = params.get('doc')
  /** 從其他頁面連結過來的切塊（`?from=` 為來源種類；只記進入時的那一個，之後點別的點不會換掉）。 */
  const [linked] = useState(() => {
    const from = params.get('from')
    const chunk = params.get('chunk')
    return from && chunk ? { chunkId: chunk, label: `從${FROM_LABEL[from] ?? '這裡'}連過來` } : null
  })
  const [q, setQ] = useState('')
  const [hiddenDocs, setHiddenDocs] = useState<Set<string>>(new Set())
  const dark = useDark()
  /** 選取後右側面板的分頁與寬度（寬度可拖曳、記住偏好）；放大鏡開彈出視窗。 */
  const [tab, setTab] = useState<'content' | 'near'>('content')
  const [panelWidth, setPanelWidth] = usePanelWidth()
  const [zoom, setZoom] = useState(false)

  const space = useQuery({ queryKey: ['vector-space', project?.id], queryFn: () => vectorSpace(project!.id), enabled: Boolean(project) })
  const near = useQuery({
    queryKey: ['neighbors', project?.id, selected],
    queryFn: () => neighbors(project!.id, selected!, 10),
    enabled: Boolean(project && selected),
  })

  const docs = useMemo(() => {
    const m = new Map<string, { name: string; color: string; count: number }>()
    for (const p of space.data?.points ?? []) {
      const d = m.get(p.documentId) ?? { name: p.sourceName, color: DOC_COLORS[m.size % DOC_COLORS.length], count: 0 }
      d.count++
      m.set(p.documentId, d)
    }
    return m
  }, [space.data])
  const visible = useMemo(() => (space.data?.points ?? []).filter((p) => !hiddenDocs.has(p.documentId)), [space.data, hiddenDocs])
  const colorOf = useMemo(() => (p: VectorPoint) => docs.get(p.documentId)?.color ?? '#888', [docs])
  const sel = space.data?.points.find((p) => p.chunkId === selected)
  const matches = q.trim() ? visible.filter((p) => `${p.snippet} ${p.heading ?? ''} ${p.sourceName}`.includes(q.trim())).slice(0, 8) : []

  const setParam = (key: string, value: string | null) =>
    setParams((p) => {
      const n = new URLSearchParams(p)
      if (value) n.set(key, value)
      else n.delete(key)
      return n
    })
  const select = (id: string | null) => setParam('chunk', id)
  const focus = focusDoc ? docs.get(focusDoc) : undefined

  return (
    <div className="mx-auto max-w-7xl space-y-4">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">向量空間</h1>
          <p className="text-sm text-muted-foreground">
            每顆球是一個切塊，位置由語意相近程度決定（UMAP 降到 3 維）；點一顆球看最相近的切塊。拖曳旋轉、滾輪縮放。
          </p>
        </div>
        <ProjectSelect />
      </header>

      <div
        className="grid gap-4 lg:grid-cols-[minmax(0,1fr)_auto_var(--panel)]"
        style={{ '--panel': sel ? `${panelWidth}px` : '20rem' } as React.CSSProperties}
      >
        <div className="relative h-[70vh] min-h-96 overflow-hidden rounded-2xl border bg-card">
          {space.isPending && <Skeleton className="size-full" />}
          {space.data && space.data.points.length === 0 && (
            <div className="flex size-full items-center justify-center p-8">
              <EmptyState icon={<Boxes className="size-8" />} title="還沒有向量座標">
                切塊建好索引後，背景會自動計算 3D 座標（幾秒到一分鐘）。
              </EmptyState>
            </div>
          )}
          {space.data && space.data.points.length > 0 && (
            <VectorScene points={visible} colorOf={colorOf} selected={selected} neighbors={near.data ?? []} onSelect={select} dark={dark} focusDoc={focusDoc} linked={linked} />
          )}
          <div className="absolute top-3 left-3 w-72">
            <div className="relative">
              <Search className="absolute top-2.5 left-2.5 size-4 text-muted-foreground" />
              <Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="搜尋切塊內容…" className="bg-background/90 pl-8 backdrop-blur" aria-label="搜尋切塊" />
            </div>
            {matches.length > 0 && (
              <ul className="mt-1 max-h-72 overflow-y-auto rounded-lg border bg-popover shadow-lg">
                {matches.map((p) => (
                  <li key={p.chunkId}>
                    <button type="button" onClick={() => { select(p.chunkId); setQ('') }} className="w-full px-3 py-2 text-left text-xs hover:bg-muted">
                      <span className="line-clamp-2">{p.snippet}</span>
                      <span className="text-muted-foreground">{p.sourceName} p.{p.pageFrom}</span>
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>
          {linked && (
            <button
              type="button"
              onClick={() => select(linked.chunkId)}
              className="absolute bottom-3 left-3 flex items-center gap-2 rounded-full bg-amber-500 px-3 py-1 text-xs font-medium text-white shadow"
              title="選取連結過來的切塊"
            >
              <span className="relative flex size-2.5">
                <span className="absolute inline-flex size-full animate-ping rounded-full bg-white/80" />
                <span className="relative inline-flex size-2.5 rounded-full bg-white" />
              </span>
              {linked.label}（琥珀色光環）
            </button>
          )}
          {focus && (
            <div className="absolute top-3 right-3 flex max-w-72 items-center gap-2 rounded-lg border bg-background/90 px-3 py-1.5 text-xs shadow-sm backdrop-blur">
              <span className="size-2.5 shrink-0 rounded-full" style={{ background: focus.color }} />
              <span className="truncate">只看：{focus.name}（{focus.count} 塊）</span>
              <button type="button" onClick={() => setParam('doc', null)} className="shrink-0 text-primary hover:underline">
                顯示全部
              </button>
            </div>
          )}
          {space.data?.build?.points != null && (
            <p className="absolute right-3 bottom-3 rounded-md bg-background/80 px-2 py-1 text-xs text-muted-foreground backdrop-blur">
              {space.data.build.points} 個切塊{space.data.build.built_at ? `・${new Date(space.data.build.built_at).toLocaleString()}` : ''}
            </p>
          )}
        </div>

        {sel ? <ResizeHandle onResize={setPanelWidth} /> : <span className="hidden lg:block" />}
        <aside className="min-w-0 space-y-4">
          {sel ? (
            <motion.section key={sel.chunkId} initial={{ opacity: 0, x: 12 }} animate={{ opacity: 1, x: 0 }} className="flex max-h-[calc(70vh+2rem)] min-h-96 flex-col rounded-2xl border bg-card">
              <div className="flex items-center gap-2 border-b px-4 py-2.5">
                <KindIcon kind={sel.kind} />
                <p className="min-w-0 flex-1 truncate text-sm" title={`${sel.sourceName} p.${sel.pageFrom}${sel.heading ? `・${sel.heading}` : ''}`}>
                  <span className="font-medium">{sel.sourceName}</span>
                  <span className="text-muted-foreground">・p.{sel.pageFrom}{sel.heading ? `・${sel.heading}` : ''}</span>
                </p>
                {linked?.chunkId === sel.chunkId && <span className="shrink-0 rounded-full bg-amber-500/15 px-2 py-0.5 text-[11px] text-amber-700 dark:text-amber-300">{linked.label}</span>}
                <button type="button" onClick={() => setZoom(true)} aria-label="放大檢視" title="放大檢視" className="rounded p-1 hover:bg-muted">
                  <ZoomIn className="size-4" />
                </button>
                <button type="button" onClick={() => select(null)} aria-label="取消選取" className="rounded p-1 hover:bg-muted">
                  <X className="size-4" />
                </button>
              </div>
              <div className="flex gap-1 border-b px-3" role="tablist" aria-label="選取切塊的分頁">
                {(['content', 'near'] as const).map((t) => (
                  <button
                    key={t}
                    type="button"
                    role="tab"
                    aria-selected={tab === t}
                    onClick={() => setTab(t)}
                    className={cn('-mb-px border-b-2 border-transparent px-3 py-2 text-xs text-muted-foreground', tab === t && 'border-primary font-medium text-foreground')}
                  >
                    {t === 'content' ? '內容' : `最相近（${near.data?.length ?? '…'}）`}
                  </button>
                ))}
                <Link to={`/projects/${project?.id}/documents?doc=${sel.documentId}`} className="ml-auto self-center text-xs text-primary hover:underline">
                  文件的切塊清單 →
                </Link>
              </div>
              <div className="min-h-0 flex-1 overflow-y-auto p-4">
                {tab === 'content' ? (
                  <div aria-label="切塊內容">
                    <ChunkById documentId={sel.documentId} chunkId={sel.chunkId} fallback={<p className="text-sm">{sel.snippet}</p>} />
                  </div>
                ) : (
                  <>
                    {near.isPending && <Skeleton className="h-32" />}
                    <ul className="space-y-1.5" aria-label="最相近的切塊">
                      {near.data?.map((n, i) => (
                        <motion.li key={n.chunkId} initial={{ opacity: 0, y: 4 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: i * 0.04 }}>
                          <button type="button" onClick={() => select(n.chunkId)} className="w-full rounded-lg p-2 text-left hover:bg-muted">
                            <div className="flex items-center gap-1.5 text-xs">
                              <span className="size-2 shrink-0 rounded-full" style={{ background: docs.get(n.documentId)?.color }} />
                              <span className="truncate">{n.sourceName}</span>
                              <span className="ml-auto shrink-0 tabular-nums text-muted-foreground">{(n.similarity * 100).toFixed(0)}%</span>
                            </div>
                            <div className="mt-1 h-1 overflow-hidden rounded-full bg-muted">
                              <div className="h-full bg-primary" style={{ width: `${Math.max(0, n.similarity) * 100}%` }} />
                            </div>
                            <p className="mt-1 line-clamp-2 text-xs text-muted-foreground">{n.snippet}</p>
                          </button>
                        </motion.li>
                      ))}
                    </ul>
                  </>
                )}
              </div>
            </motion.section>
          ) : (
            <p className="rounded-2xl border border-dashed p-4 text-sm text-muted-foreground">點一顆球，或用左上角搜尋，看它最相近的切塊。</p>
          )}
          <section className="rounded-2xl border bg-card p-4">
            <h3 className="mb-2 text-xs font-semibold text-muted-foreground">文件（點名稱聚焦、點數量隱藏或顯示）</h3>
            <ul className="space-y-1">
              {[...docs.entries()].map(([id, d]) => (
                <li key={id} className={cn('flex items-center gap-1 rounded text-xs', focusDoc === id && 'bg-primary/10', hiddenDocs.has(id) && 'opacity-40')}>
                  <button
                    type="button"
                    onClick={() => setParam('doc', focusDoc === id ? null : id)}
                    className="flex min-w-0 flex-1 items-center gap-2 rounded px-1 py-0.5 text-left hover:bg-muted"
                    title="聚焦這份文件"
                  >
                    <span className="size-2.5 shrink-0 rounded-full" style={{ background: d.color }} />
                    <span className="truncate">{d.name}</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => setHiddenDocs((h) => { const n = new Set(h); if (n.has(id)) n.delete(id); else n.add(id); return n })}
                    className="shrink-0 rounded px-1.5 py-0.5 text-muted-foreground hover:bg-muted"
                    title={hiddenDocs.has(id) ? '顯示' : '隱藏'}
                  >
                    {d.count}
                  </button>
                </li>
              ))}
            </ul>
          </section>
        </aside>
      </div>
      <Dialog open={zoom && Boolean(sel)} onOpenChange={setZoom}>
        <DialogContent className="max-h-[90vh] w-[95vw] max-w-6xl overflow-y-auto sm:max-w-6xl">
          {sel && (
            <>
              <DialogHeader>
                <DialogTitle className="flex items-center gap-2">
                  <KindIcon kind={sel.kind} />
                  {sel.sourceName}
                </DialogTitle>
                <DialogDescription>
                  第 {sel.pageFrom} 頁{sel.heading ? `・${sel.heading}` : ''}
                </DialogDescription>
              </DialogHeader>
              <ChunkById documentId={sel.documentId} chunkId={sel.chunkId} fallback={<p className="text-sm">{sel.snippet}</p>} />
            </>
          )}
        </DialogContent>
      </Dialog>
    </div>
  )
}

/** 面板寬度的限制與記憶。 */
const PANEL_MIN = 480
const PANEL_KEY = 'docrefinery.vectorPanel'

/** 右側面板寬度：預設畫面的 40%（至少 480px），拖曳後記住。 */
function usePanelWidth(): [number, (w: number) => void] {
  const [w, setW] = useState(() => {
    let saved: number | null = null
    try {
      saved = Number(localStorage.getItem(PANEL_KEY)) || null
    } catch {
      // 無法讀取時用預設
    }
    return clampPanel(saved ?? window.innerWidth * 0.4)
  })
  const set = (next: number) => {
    const v = clampPanel(next)
    setW(v)
    try {
      localStorage.setItem(PANEL_KEY, String(Math.round(v)))
    } catch {
      // 記不住只影響下次
    }
  }
  return [w, set]
}

/** 面板寬度限制在 480px～畫面 70%。 */
function clampPanel(w: number): number {
  return Math.max(PANEL_MIN, Math.min(w, window.innerWidth * 0.7))
}

/** 面板左緣的拖曳把手：往左拖加寬、往右拖變窄。 */
function ResizeHandle({ onResize }: { onResize: (w: number) => void }) {
  return (
    <div
      role="separator"
      aria-orientation="vertical"
      aria-label="拖曳調整面板寬度"
      title="拖曳調整寬度"
      className="hidden w-1.5 cursor-col-resize rounded-full bg-border transition-colors hover:bg-primary/50 lg:block"
      onPointerDown={(e) => {
        const el = e.currentTarget
        el.setPointerCapture(e.pointerId)
        const move = (ev: PointerEvent) => onResize(window.innerWidth - ev.clientX - 32)
        const up = () => {
          el.removeEventListener('pointermove', move)
          el.removeEventListener('pointerup', up)
        }
        el.addEventListener('pointermove', move)
        el.addEventListener('pointerup', up)
      }}
    />
  )
}
