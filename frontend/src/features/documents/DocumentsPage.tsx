import { keepPreviousData, useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query'
import { AnimatePresence, motion } from 'framer-motion'
import { Boxes, CheckCircle2, RotateCcw, FileText, Loader2, UploadCloud, XCircle } from 'lucide-react'
import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { EmptyState } from '@/components/common/EmptyState'
import { StatBadge } from '@/components/common/StatBadge'
import { ProjectSelect } from '@/components/layout/ProjectSelect'
import { useHold } from '@/hooks/useHold'
import { useReplay } from '@/hooks/useReplay'
import { Skeleton } from '@/components/ui/skeleton'
import { useCurrentProject } from '@/hooks/useCurrentProject'
import { type DocumentRow, documents, stageSamples, type TimelineStage, timeline, upload } from '@/lib/admin'
import { cn } from '@/lib/utils'
import { ChunkBrowser } from './ChunkBrowser'
import { DocFlow, MiniFlow } from './DocFlow'
import { docCollapsed, replayTimeline } from './docLanes'
import { active, cardStatus } from './stages'

/** 上傳中的檔案（顯示進度列）。 */
interface Uploading {
  name: string
  state: 'uploading' | 'done' | 'failed'
  message?: string
}

/**
 * 上傳與進度：拖放上傳；每份文件一列，顯示處理進度條與目前階段；選一份文件看完整流水線，
 * 點各階段看明細（切塊階段展開切塊瀏覽）。有處理中的文件時每 3 秒更新。
 */
export function DocumentsPage() {
  const { project } = useCurrentProject()
  const [params, setParams] = useSearchParams()
  const selected = params.get('doc')
  const qc = useQueryClient()
  const [uploads, setUploads] = useState<Uploading[]>([])

  const docs = useQuery({ queryKey: ['documents', project?.id], queryFn: () => documents(project!.id), enabled: Boolean(project) })
  const timelines = useQueries({
    queries: (docs.data ?? []).map((d) => ({
      queryKey: ['timeline', d.documentId],
      queryFn: () => timeline(d.documentId),
      refetchInterval: (q: { state: { data?: TimelineStage[] } }) => (active(q.state.data) || !q.state.data ? 3000 : false),
    })),
  })
  const byDoc = useMemo(() => {
    const m = new Map<string, TimelineStage[]>()
    ;(docs.data ?? []).forEach((d, i) => timelines[i]?.data && m.set(d.documentId, timelines[i].data!))
    return m
  }, [docs.data, timelines])

  const send = useMutation({
    mutationFn: (f: File) => upload(project!.id, f),
    onMutate: (f) => setUploads((u) => [{ name: f.name, state: 'uploading' }, ...u.filter((x) => x.name !== f.name)]),
    onSuccess: (r, f) => {
      setUploads((u) => u.map((x) => (x.name === f.name ? { ...x, state: 'done', message: r.duplicate ? '已存在，沿用先前的解析' : '已排入處理' } : x)))
      qc.invalidateQueries({ queryKey: ['documents', project?.id] })
      select(r.documentId)
    },
    onError: (e, f) => setUploads((u) => u.map((x) => (x.name === f.name ? { ...x, state: 'failed', message: (e as Error).message } : x))),
  })

  function select(id: string) {
    setParams((p) => {
      const n = new URLSearchParams(p)
      n.set('doc', id)
      return n
    })
  }

  const current = docs.data?.find((d) => d.documentId === selected) ?? null

  return (
    <div className="mx-auto max-w-7xl space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">上傳與進度</h1>
          <p className="text-sm text-muted-foreground">上傳後自動解析、切塊、摘要、表格入庫；每個階段的成果都能點開看。</p>
        </div>
        <ProjectSelect />
      </header>

      <DropZone disabled={!project} onFiles={(files) => files.forEach((f) => send.mutate(f))} />
      <AnimatePresence>
        {uploads.slice(0, 4).map((u) => (
          <motion.div key={u.name} initial={{ opacity: 0, height: 0 }} animate={{ opacity: 1, height: 'auto' }} exit={{ opacity: 0 }} className="flex items-center gap-2 text-sm">
            {u.state === 'uploading' && <Loader2 className="size-4 animate-spin text-primary" />}
            {u.state === 'done' && <CheckCircle2 className="size-4 text-emerald-500" />}
            {u.state === 'failed' && <XCircle className="size-4 text-destructive" />}
            <span className="font-medium">{u.name}</span>
            <span className="text-muted-foreground">{u.message ?? '上傳中…'}</span>
          </motion.div>
        ))}
      </AnimatePresence>

      <div className="grid gap-6 lg:grid-cols-[22rem_minmax(0,1fr)]">
        <section aria-label="文件清單" className="space-y-2">
          {docs.isPending && Array.from({ length: 5 }, (_, i) => <Skeleton key={i} className="h-16 rounded-xl" />)}
          {docs.data?.length === 0 && <EmptyState icon={<FileText />} title="還沒有文件" />}
          {docs.data?.map((d, i) => (
            <DocCard key={d.documentId} doc={d} stages={byDoc.get(d.documentId)} index={i} selected={d.documentId === selected} onClick={() => select(d.documentId)} />
          ))}
        </section>
        <section aria-label="處理明細" className="min-w-0">
          {current ? (
            <DocDetail doc={current} stages={byDoc.get(current.documentId)} projectId={project!.id} />
          ) : (
            <EmptyState icon={<FileText className="size-8" />} title="選一份文件看處理流程" />
          )}
        </section>
      </div>
    </div>
  )
}

/** 拖放或點選上傳。 */
function DropZone({ onFiles, disabled }: { onFiles: (files: File[]) => void; disabled?: boolean }) {
  const [over, setOver] = useState(false)
  const input = useRef<HTMLInputElement>(null)
  return (
    <motion.button
      type="button"
      disabled={disabled}
      onClick={() => input.current?.click()}
      onDragOver={(e) => {
        e.preventDefault()
        setOver(true)
      }}
      onDragLeave={() => setOver(false)}
      onDrop={(e) => {
        e.preventDefault()
        setOver(false)
        onFiles([...e.dataTransfer.files])
      }}
      animate={{ scale: over ? 1.01 : 1 }}
      className={cn(
        'flex w-full flex-col items-center gap-2 rounded-2xl border-2 border-dashed p-8 text-center transition-colors',
        over ? 'border-primary bg-primary/5' : 'border-border hover:border-primary/50 hover:bg-muted/30',
      )}
    >
      <motion.span animate={over ? { y: [0, -4, 0] } : { y: 0 }} transition={{ repeat: over ? Infinity : 0, duration: 0.8 }}>
        <UploadCloud className="size-8 text-primary" />
      </motion.span>
      <span className="font-medium">拖放 PDF 到這裡，或點一下選擇檔案</span>
      <span className="text-xs text-muted-foreground">可一次多個；相同檔案會沿用先前的解析</span>
      <input
        ref={input}
        type="file"
        multiple
        accept=".pdf,application/pdf"
        className="hidden"
        onChange={(e) => {
          onFiles([...(e.target.files ?? [])])
          e.target.value = ''
        }}
      />
    </motion.button>
  )
}

/** 文件卡：名稱、進度條、目前階段。 */
function DocCard({ doc, stages, index, selected, onClick }: { doc: DocumentRow; stages?: TimelineStage[]; index: number; selected: boolean; onClick: () => void }) {
  const running = active(stages)
  return (
    <motion.button
      type="button"
      onClick={onClick}
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ delay: Math.min(index, 10) * 0.03 }}
      className={cn('w-full rounded-xl border bg-card p-3 text-left shadow-xs transition-shadow hover:shadow-md', selected && 'border-primary ring-2 ring-primary/20')}
    >
      <div className="flex items-center gap-2">
        <FileText className="size-4 shrink-0 text-primary" />
        <span className="truncate text-sm font-medium" title={doc.sourceName}>
          {doc.sourceName}
        </span>
      </div>
      <div className="mt-2">
        <MiniFlow stages={stages} />
      </div>
      <p className="mt-1.5 flex items-center gap-1.5 text-xs text-muted-foreground">
        {running && <Loader2 className="size-3 animate-spin text-primary" />}
        {cardStatus(stages)}
        <span className="ml-auto">{doc.pageCount ?? doc.totalPages} 頁・{doc.tableCount} 表</span>
      </p>
    </motion.button>
  )
}

/** 文件明細：流水線（可點階段）＋階段明細。 */
function DocDetail({ doc, stages, projectId }: { doc: DocumentRow; stages?: TimelineStage[]; projectId: string }) {
  // picked：下方明細顯示哪一關（預設切塊）；userPicked：使用者點過關卡（點過就不自動收起）
  const [picked, setPicked] = useState<string>('index')
  const [userPicked, setUserPicked] = useState(false)
  // 重播：已處理完的文件把各階段逐一重跑一次動畫
  const replay = useReplay(stages?.length ?? 0, 3200)
  // 親眼看著處理完時先停留 2 秒再收成完成列
  const holding = useHold(active(stages), 2000)
  // 各階段最近產出的實際資料：處理中每 3 秒更新；處理結束時 key 跟著變、再抓一次拿到最終結果（期間沿用上一份，清單不閃）
  const busy = active(stages)
  const samples = useQuery({
    queryKey: ['samples', doc.documentId, busy],
    queryFn: () => stageSamples(doc.documentId),
    enabled: Boolean(stages),
    refetchInterval: busy ? 3000 : false,
    placeholderData: keepPreviousData,
    retry: false,
  })
  // 換文件時回到預設（處理完的會收成完成列）
  useEffect(() => {
    setPicked('index')
    setUserPicked(false)
  }, [doc.documentId])
  if (!stages) return <Skeleton className="h-64 rounded-2xl" />
  const collapsed = docCollapsed({ active: active(stages), replaying: replay.playing, userPicked, holding })
  const n = (k: string, s: string) => Number(stages.find((x) => x.stage === s)?.counts?.[k] ?? 0)
  const shown = replay.step != null ? replayTimeline(stages, replay.step) : stages
  const stage = replay.step != null ? (shown[Math.min(replay.step, shown.length) - 1] ?? stages[0]) : (stages.find((s) => s.stage === picked) ?? stages[0])
  return (
    <div className="space-y-4">
      <div className="rounded-2xl border bg-card p-4 shadow-xs">
        <div className="mb-3 flex items-center gap-2">
          <h2 className="min-w-0 flex-1 truncate font-medium">{doc.sourceName}</h2>
          <Link
            to={`/projects/${projectId}/vectors?doc=${doc.documentId}`}
            className="inline-flex shrink-0 items-center gap-1 rounded-lg border px-2.5 py-1 text-xs hover:bg-muted"
            title="在向量空間看這份文件的切塊"
          >
            <Boxes className="size-3.5" /> 向量
          </Link>
          {!active(stages) && (
            <button
              type="button"
              onClick={() => (replay.playing ? replay.stop() : replay.start())}
              className="inline-flex shrink-0 items-center gap-1 rounded-lg border px-2.5 py-1 text-xs hover:bg-muted"
            >
              <RotateCcw className={cn('size-3.5', replay.playing && 'animate-spin')} /> {replay.playing ? '停止重播' : '重播處理過程'}
            </button>
          )}
        </div>
        <DocFlow
          stages={shown}
          samples={samples.data}
          selected={stage.stage}
          onSelect={(k) => { replay.stop(); setPicked(k); setUserPicked(true) }}
          collapse={{
            collapsed,
            doneLabel: stages.some((x) => x.status === 'FAILED')
              ? '處理結束，有階段失敗，點關卡看原因'
              : `處理完成：${n('chunks', 'index')} 塊・${n('tables', 'table')} 表・${n('facts', 'table')} 筆事實，切塊在下方 ↓`,
            onExpand: () => setUserPicked(true),
          }}
        />
      </div>
      <motion.div key={stage.stage} initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} className="rounded-2xl border bg-card p-4 shadow-xs">
        <div className="mb-3 flex flex-wrap items-center gap-2">
          <h3 className="font-medium">{stage.label}</h3>
          {Object.entries(stage.counts ?? {})
            .filter(([, v]) => typeof v === 'number')
            .map(([k, v]) => (
              <StatBadge key={k} value={Number(v).toLocaleString()} label={COUNT_LABEL[k] ?? k} tone={k === 'review' || k === 'invalid' ? (Number(v) > 0 ? 'warn' : 'default') : 'default'} />
            ))}
        </div>
        {stage.error && <p className="mb-3 rounded-lg bg-destructive/10 p-3 text-sm text-destructive">{stage.error}</p>}
        {stage.stage === 'index' && stage.status === 'DONE' ? (
          <ChunkBrowser documentId={doc.documentId} projectId={projectId} />
        ) : (
          <p className="text-sm text-muted-foreground">{STAGE_HINT[stage.stage] ?? ''}</p>
        )}
      </motion.div>
    </div>
  )
}

/** 數量欄位的中文。 */
const COUNT_LABEL: Record<string, string> = {
  pagesDone: '已解析頁',
  totalPages: '總頁數',
  attempts: '嘗試次數',
  maxAttempts: '上限',
  chunks: '切塊',
  sections: '章節',
  rewritten: '重寫',
  review: '待審',
  summaries: '摘要',
  tables: '表格',
  facts: '數值',
  invalid: '無效',
  categorized: '已歸類',
  factsWithDimensions: '有維度',
}

/** 各階段的說明。 */
const STAGE_HINT: Record<string, string> = {
  upload: '原始檔已存入物件儲存，依內容雜湊去重。',
  parse: 'docling 解析版面、文字、表格與圖片；掃描頁表格會改看截圖重建。',
  index: '切塊完成後可在這裡瀏覽每一塊的內容。',
  digest: '依章節產生摘要並合成文件摘要，由 Jev 檢查是否有原文依據。',
  classify: '每個切塊歸到專案議題；信心不足的列入待審。',
  summary: '依「報告 × 議題」產生摘要。',
  table: '表格逐格入庫：數值、單位、期間正規化，並驗證。',
  align: '表格歸類到專案的表格種類，列欄標籤對齊標準維度。',
}
