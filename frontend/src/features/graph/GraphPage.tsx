import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Crosshair, ExternalLink, Loader2, Network, RefreshCw, Search, Table2, X } from 'lucide-react'
import { useMemo, useRef, useState } from 'react'
import { EmptyState } from '@/components/common/EmptyState'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Skeleton } from '@/components/ui/skeleton'
import { useCurrentProject } from '@/hooks/useCurrentProject'
import { useDark } from '@/hooks/useDark'
import {
  factValue,
  type FactRow,
  graph,
  graphFacts,
  KINDS,
  layoutGraph,
  nodeDetail,
  nodeMeta,
  parseHighlights,
  PICKABLE,
  rebuildGraph,
  searchNodes,
  type Selection,
  selectionText,
  type Vec3,
  visibleGraph,
  topicFocus,
  FOCUS_KINDS,
  type GraphNode,
} from '@/lib/insight'
import { viewerUrl } from '@/lib/query'
import { cn } from '@/lib/utils'
import { GraphScene } from './GraphScene'

/** 空的查數值選取。 */
const emptySelection = (): Selection => ({ regions: new Set(), indicators: new Set(), years: new Set() })

/**
 * 圖譜（輕量 GraphRAG）：專案的文件、表格種類、議題、指標、地區、年度與連線的 3D 力導向圖。
 * 點節點在右側看內容（文件摘要、表格重點、指標各年數值）與相連節點；搜尋可把圖外的節點加進來；
 * 勾選地區、指標、年度後「查數值」組成表格事實查詢。
 */
export function GraphPage() {
  const { project } = useCurrentProject()
  if (!project) return <Skeleton className="mx-auto h-96 max-w-7xl rounded-2xl" />
  // 換專案時重設選取與搜尋加入的節點
  return <GraphView key={project.id} projectId={project.id} topics={project.topics.map((t) => t.name)} />
}

/** 一個專案的圖譜畫面；topics 是專案議題名稱（上方快速點選）。 */
function GraphView({ projectId, topics }: { projectId: string; topics: string[] }) {
  const client = useQueryClient()
  const dark = useDark()
  const [kinds, setKinds] = useState(() => new Set(Object.keys(KINDS).filter((k) => KINDS[k].on)))
  /** 搜尋後加入圖中的節點 id。 */
  const [included, setIncluded] = useState<string[]>([])
  const [selected, setSelected] = useState<string | null>(null)
  const [q, setQ] = useState('')
  const [selection, setSelection] = useState<Selection>(emptySelection)
  /** 已勾選節點的 id（光環用）。 */
  const [pickedIds, setPickedIds] = useState<Set<string>>(new Set())
  const [facts, setFacts] = useState<FactRow[] | null>(null)

  /** 抓過的種類（只增不減）：取消勾選只在畫面隱藏，不重新抓資料。 */
  const [fetchedKinds, setFetchedKinds] = useState(() => new Set(kinds))
  /** 聚焦中的議題（名稱）：圖上突顯議題、它的文件與文件的子項，右側列出子項。 */
  const [focusTopic, setFocusTopic] = useState<string | null>(null)
  /** 按「只看」之前的種類勾選（再按一次或「顯示全部」時還原）。 */
  const [beforeSolo, setBeforeSolo] = useState<Set<string> | null>(null)
  const kindList = Object.keys(KINDS).filter((k) => fetchedKinds.has(k))
  const view = useQuery({
    queryKey: ['graph', projectId, kindList.join(','), included.join(',')],
    queryFn: () => graph(projectId, kindList, included),
    placeholderData: (prev) => prev,
  })
  /** 已排過的座標：之後加入的節點只排新的，舊節點不動（圖不會重新散開）。 */
  const placed = useRef<Map<string, Vec3>>(new Map())
  const positions = useMemo(() => {
    const p = layoutGraph(view.data?.nodes ?? [], view.data?.edges ?? [], placed.current)
    placed.current = p
    return p
  }, [view.data])
  const shown = useMemo(
    () => visibleGraph(view.data?.nodes ?? [], view.data?.edges ?? [], kinds, new Set()),
    [view.data, kinds],
  )
  const focus = useMemo(
    () => (focusTopic ? topicFocus(view.data?.nodes ?? [], view.data?.edges ?? [], focusTopic) : null),
    [view.data, focusTopic],
  )
  const detail = useQuery({ queryKey: ['graph-node', selected], queryFn: () => nodeDetail(selected!), enabled: Boolean(selected) })
  const found = useMutation({ mutationFn: (text: string) => searchNodes(projectId, text) })
  const rebuild = useMutation({
    mutationFn: () => rebuildGraph(projectId),
    onSuccess: () => client.invalidateQueries({ queryKey: ['graph', projectId] }),
  })
  const query = useMutation({ mutationFn: () => graphFacts(projectId, selection), onSuccess: setFacts })

  const toggleKind = (k: string) => {
    setKinds((s) => {
      const n = new Set(s)
      if (n.has(k)) n.delete(k)
      else n.add(k)
      return n
    })
    // 第一次打開的種類才需要抓資料
    setFetchedKinds((s) => (s.has(k) ? s : new Set([...s, k])))
  }
  /** 「只看」這一類：只留這一類；已經只看這類時還原先前的勾選。 */
  const soloKind = (k: string) => {
    if (beforeSolo && kinds.size === 1 && kinds.has(k)) {
      setKinds(beforeSolo)
      setBeforeSolo(null)
      return
    }
    setBeforeSolo((b) => b ?? kinds)
    setKinds(new Set([k]))
    setFetchedKinds((s) => (s.has(k) ? s : new Set([...s, k])))
  }
  /** 點議題：聚焦（再點一次取消）；選取中的節點一併取消，右側改列子項。 */
  const toggleFocus = (t: string) => {
    setFocusTopic((f) => (f === t ? null : t))
    setSelected(null)
  }
  /** 搜尋結果點選：不在圖中就加入，再選取。 */
  const pickResult = (id: string) => {
    if (!view.data?.nodes.some((n) => n.id === id)) setIncluded((s) => [...s, id])
    setSelected(id)
  }
  const node = detail.data?.node
  const field = node ? PICKABLE[node.kind] : undefined
  /** 節點是否已勾選查數值。 */
  const picked = (n: GraphNode) => Boolean(PICKABLE[n.kind] && selection[PICKABLE[n.kind]].has(n.key))
  /** 勾選／取消地區、指標、年度節點（節點內容與議題子項清單共用）。 */
  const togglePickNode = (n: GraphNode) => {
    const f = PICKABLE[n.kind]
    if (!f) return
    const on = picked(n)
    setSelection((s) => {
      const next = { ...s, [f]: new Set(s[f]) }
      if (on) next[f].delete(n.key)
      else next[f].add(n.key)
      return next
    })
    setPickedIds((s) => {
      const next = new Set(s)
      if (on) next.delete(n.id)
      else next.add(n.id)
      return next
    })
  }
  const isPicked = Boolean(node && picked(node))
  const togglePick = () => {
    if (node) togglePickNode(node)
  }
  const build = view.data?.build
  const hasSelection = selection.regions.size + selection.indicators.size + selection.years.size > 0

  return (
    <div className="mx-auto max-w-7xl space-y-4">
      <section className="space-y-3 rounded-2xl border bg-card p-4">
        <div className="flex flex-wrap items-center gap-2" role="group" aria-label="節點種類">
          {Object.entries(KINDS).map(([k, { label, color }]) => (
            <span key={k} className={cn('flex items-center overflow-hidden rounded-full border text-sm', !kinds.has(k) && 'opacity-40')}>
              <button type="button" aria-pressed={kinds.has(k)} onClick={() => toggleKind(k)} className="flex items-center gap-1.5 py-1 pr-2 pl-3 hover:bg-muted">
                <span className="size-2.5 rounded-full" style={{ backgroundColor: color }} />
                {label}
              </button>
              <button
                type="button"
                onClick={() => soloKind(k)}
                aria-label={`只看${label}`}
                title={`只看${label}`}
                className={cn(
                  'border-l px-1.5 py-1 text-muted-foreground hover:bg-muted hover:text-foreground',
                  kinds.size === 1 && kinds.has(k) && 'bg-primary/10 text-primary',
                )}
              >
                <Crosshair className="size-3.5" />
              </button>
            </span>
          ))}
          {beforeSolo && (
            <button
              type="button"
              onClick={() => {
                setKinds(beforeSolo)
                setBeforeSolo(null)
              }}
              className="text-xs text-primary hover:underline"
            >
              顯示全部
            </button>
          )}
          <span className="ml-auto text-xs text-muted-foreground">
            {build?.builtAt ? `節點 ${build.nodes}、連線 ${build.edges}（建於 ${new Date(build.builtAt).toLocaleString()}）` : '尚未建圖'}
          </span>
        </div>
        {topics.length > 0 && (
          <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="專案議題">
            <span className="text-xs text-muted-foreground">議題</span>
            {topics.map((t) => (
              <button
                key={t}
                type="button"
                aria-pressed={focusTopic === t}
                onClick={() => toggleFocus(t)}
                className={cn(
                  'rounded-full border px-2.5 py-0.5 text-xs transition-colors',
                  focusTopic === t
                    ? 'border-pink-600 bg-pink-600 text-white'
                    : 'border-pink-600/30 text-pink-700 hover:bg-pink-600/10 dark:text-pink-300',
                )}
              >
                {t}
              </button>
            ))}
            {focusTopic && !focus && <span className="text-xs text-muted-foreground">圖譜中還沒有這個議題</span>}
          </div>
        )}
        <form
          className="flex flex-wrap items-center gap-2"
          onSubmit={(e) => {
            e.preventDefault()
            if (q.trim()) found.mutate(q.trim())
          }}
        >
          <div className="relative min-w-64 flex-1">
            <Search className="absolute top-1/2 left-2.5 size-4 -translate-y-1/2 text-muted-foreground" />
            <Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="搜尋節點（例如 可支配所得、臺中市、2023）" className="pl-8" aria-label="搜尋節點" />
          </div>
          <Button type="submit" variant="secondary" disabled={found.isPending}>
            搜尋
          </Button>
          <Button type="button" variant="outline" onClick={() => rebuild.mutate()} disabled={rebuild.isPending}>
            {rebuild.isPending ? <Loader2 className="size-4 animate-spin" /> : <RefreshCw className="size-4" />}
            重建圖譜
          </Button>
        </form>
        {found.data && (
          <ul className="flex flex-wrap gap-1.5" aria-label="搜尋結果">
            {found.data.length === 0 && <li className="text-sm text-muted-foreground">找不到</li>}
            {found.data.map((n) => (
              <li key={n.id}>
                <button type="button" onClick={() => pickResult(n.id)} className="rounded-lg border px-2 py-1 text-left text-sm hover:bg-muted">
                  <span style={{ color: KINDS[n.kind]?.color }}>{KINDS[n.kind]?.label ?? n.kind}</span>：
                  {n.label.length > 40 ? `${n.label.slice(0, 40)}…` : n.label}
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <div className="grid gap-4 lg:grid-cols-[1fr_22rem]">
        <section className="relative h-[34rem] overflow-hidden rounded-2xl border bg-card" data-testid="graph-canvas">
          {view.isPending ? (
            <Skeleton className="size-full" />
          ) : view.isError ? (
            <p className="p-4 text-sm text-destructive">載入失敗：{view.error.message}</p>
          ) : view.data.nodes.length === 0 ? (
            <div className="p-6">
              <EmptyState icon={<Network className="size-8" />} title="圖譜還沒有節點">
                文件處理完成後會自動建圖，也可以按「重建圖譜」。
              </EmptyState>
            </div>
          ) : (
            <GraphScene
              nodes={shown.nodes}
              edges={shown.edges}
              positions={positions}
              selected={selected}
              focus={focus?.ids ?? null}
              picked={pickedIds}
              onSelect={setSelected}
              dark={dark}
            />
          )}
          {view.data && view.data.nodes.length > 0 && (
            <p className="pointer-events-none absolute bottom-3 left-3 rounded-md bg-background/80 px-2 py-1 text-xs text-muted-foreground">
              顯示 {shown.nodes.length} 個節點、{shown.edges.length} 條連線・拖曳旋轉、滾輪縮放、點節點看內容
            </p>
          )}
        </section>

        <aside className="max-h-[34rem] space-y-3 overflow-y-auto rounded-2xl border bg-card p-4" aria-label="節點內容">
          {!selected && focus ? (
            <FocusPanel focus={focus} onSelect={setSelected} picked={picked} onPick={togglePickNode} onClose={() => setFocusTopic(null)} />
          ) : !selected ? (
            <p className="text-sm text-muted-foreground">（點選節點或上方議題看內容）</p>
          ) : detail.isPending ? (
            <Skeleton className="h-40" />
          ) : detail.isError ? (
            <p className="text-sm text-destructive">載入失敗：{detail.error.message}</p>
          ) : (
            <>
              <div className="flex items-start justify-between gap-2">
                <h3 className="font-semibold">{detail.data.node.label}</h3>
                <button type="button" onClick={() => setSelected(null)} className="text-muted-foreground hover:text-foreground" aria-label="取消選取">
                  <X className="size-4" />
                </button>
              </div>
              <p className="text-xs text-muted-foreground">{nodeMeta(detail.data.node)}</p>
              {field && (
                <label className="flex items-center gap-2 rounded-lg bg-amber-500/10 px-2 py-1.5 text-sm">
                  <input type="checkbox" checked={isPicked} onChange={togglePick} />
                  加入查數值的選取
                </label>
              )}
              {detail.data.content.digest && <p className="text-sm whitespace-pre-line">{detail.data.content.digest}</p>}
              {detail.data.content.summary && (
                <ul className="list-disc space-y-1 pl-5 text-sm">
                  {parseHighlights(detail.data.content.summary).map((h, i) => (
                    <li key={i}>{h}</li>
                  ))}
                </ul>
              )}
              {detail.data.content.facts && <FactTable rows={detail.data.content.facts.slice(0, 80)} compact />}
              <h4 className="pt-1 text-sm font-medium">相連節點</h4>
              <ul className="space-y-1 text-sm">
                {detail.data.neighbors.map((n) => (
                  <li key={`${n.node.id}-${n.edgeKind}`}>
                    <button type="button" onClick={() => setSelected(n.node.id)} className="text-left hover:underline">
                      <span style={{ color: KINDS[n.node.kind]?.color }}>{KINDS[n.node.kind]?.label ?? n.node.kind}</span>：{n.node.label}
                    </button>
                    <span className="ml-1 text-xs text-muted-foreground">
                      {n.edgeKind}
                      {n.weight > 1 ? `（${n.weight}）` : ''}
                    </span>
                  </li>
                ))}
              </ul>
            </>
          )}
        </aside>
      </div>

      <section className="space-y-3 rounded-2xl border bg-card p-4">
        <div className="flex flex-wrap items-center gap-2">
          <h3 className="flex items-center gap-1.5 font-semibold">
            <Table2 className="size-4 text-primary" /> 查數值
          </h3>
          <span className="text-sm text-muted-foreground">{selectionText(selection)}</span>
          <div className="ml-auto flex gap-2">
            <Button onClick={() => query.mutate()} disabled={!hasSelection || query.isPending}>
              {query.isPending && <Loader2 className="size-4 animate-spin" />}
              查數值
            </Button>
            <Button
              variant="outline"
              onClick={() => {
                setSelection(emptySelection())
                setPickedIds(new Set())
                setFacts(null)
              }}
            >
              清除選取
            </Button>
          </div>
        </div>
        <p className="text-xs text-muted-foreground">點地區、指標或年度節點，勾選「加入查數值的選取」後按查數值。</p>
        {query.isError && <p className="text-sm text-destructive">查詢失敗：{query.error.message}</p>}
        {facts && (facts.length ? <FactTable rows={facts} /> : <p className="text-sm text-muted-foreground">沒有符合的數值</p>)}
      </section>
    </div>
  )
}

/** 事實表：節點內容用精簡版（年度、地區、項目、數值），查數值加指標與來源。 */
function FactTable({ rows, compact = false }: { rows: FactRow[]; compact?: boolean }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full text-sm">
        <thead className="text-left text-xs text-muted-foreground">
          <tr className="border-b">
            <th className="py-1.5 pr-2 font-medium">年度</th>
            <th className="py-1.5 pr-2 font-medium">地區</th>
            {!compact && <th className="py-1.5 pr-2 font-medium">指標</th>}
            <th className="py-1.5 pr-2 font-medium">項目</th>
            <th className="py-1.5 pr-2 text-right font-medium">數值</th>
            {!compact && <th className="py-1.5 font-medium">來源</th>}
          </tr>
        </thead>
        <tbody>
          {rows.map((r, i) => (
            <tr key={i} className="border-b last:border-0">
              <td className="py-1.5 pr-2">{r.period || '—'}</td>
              <td className="py-1.5 pr-2">{r.region || '全國'}</td>
              {!compact && <td className="py-1.5 pr-2">{r.indicator || '—'}</td>}
              <td className="py-1.5 pr-2">{r.label}</td>
              <td className="py-1.5 pr-2 text-right tabular-nums">{factValue(r)}</td>
              {!compact && (
                <td className="py-1.5">
                  <a href={viewerUrl(r.documentId, r.pageNo)} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-primary hover:underline">
                    {r.sourceName} 第 {r.pageNo} 頁
                    <ExternalLink className="size-3" />
                  </a>
                </td>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

/** 子項種類的中文。 */
const FOCUS_LABEL: Record<string, string> = { REGION: '地區', INDICATOR: '指標', PERIOD: '年度', CATEGORY: '表格種類' }

/**
 * 議題聚焦的右側清單：相關文件數與子項（地區、指標、年度、表格種類），可只看一類；
 * 點名稱看節點內容，地區／指標／年度可直接勾選查數值。
 */
export function FocusPanel({
  focus,
  onSelect,
  picked,
  onPick,
  onClose,
}: {
  focus: NonNullable<ReturnType<typeof topicFocus>>
  onSelect: (id: string) => void
  picked: (n: GraphNode) => boolean
  onPick: (n: GraphNode) => void
  onClose: () => void
}) {
  const [only, setOnly] = useState<string | null>(null)
  const kinds = FOCUS_KINDS.filter((k) => focus.children[k].length > 0)
  const rows = kinds.filter((k) => !only || k === only).flatMap((k) => focus.children[k])
  const total = kinds.reduce((a, k) => a + focus.children[k].length, 0)
  return (
    <div className="space-y-3">
      <div className="flex items-start justify-between gap-2">
        <h3 className="font-semibold" style={{ color: KINDS.TOPIC.color }}>
          {focus.topic.label}
        </h3>
        <button type="button" onClick={onClose} className="text-muted-foreground hover:text-foreground" aria-label="取消聚焦">
          <X className="size-4" />
        </button>
      </div>
      <p className="text-xs text-muted-foreground">
        議題・相關文件 {focus.docs.size} 份・子項 {total} 個
      </p>
      <div className="flex flex-wrap gap-1" role="group" aria-label="子項種類">
        <button
          type="button"
          aria-pressed={!only}
          onClick={() => setOnly(null)}
          className={cn('rounded-full border px-2 py-0.5 text-xs', !only && 'border-primary bg-primary/10 text-primary')}
        >
          全部
        </button>
        {kinds.map((k) => (
          <button
            key={k}
            type="button"
            aria-pressed={only === k}
            onClick={() => setOnly(only === k ? null : k)}
            className={cn('rounded-full border px-2 py-0.5 text-xs', only === k && 'border-primary bg-primary/10 text-primary')}
          >
            {FOCUS_LABEL[k]} {focus.children[k].length}
          </button>
        ))}
      </div>
      {rows.length === 0 && <p className="text-sm text-muted-foreground">相關文件沒有地區、指標或年度</p>}
      <ul className="space-y-1 text-sm" aria-label="議題子項">
        {rows.map((n) => (
          <li key={n.id} className="flex items-center gap-2">
            {PICKABLE[n.kind] ? (
              <input type="checkbox" checked={picked(n)} onChange={() => onPick(n)} aria-label={`勾選 ${n.label}`} />
            ) : (
              <span className="w-[13px]" />
            )}
            <button type="button" onClick={() => onSelect(n.id)} className="min-w-0 truncate text-left hover:underline">
              <span style={{ color: KINDS[n.kind]?.color }}>{FOCUS_LABEL[n.kind]}</span>：{n.label}
            </button>
          </li>
        ))}
      </ul>
    </div>
  )
}
