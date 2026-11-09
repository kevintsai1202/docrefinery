import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AnimatePresence, motion } from 'framer-motion'
import { ChevronDown, History, Loader2, Presentation, RotateCcw, ScrollText, Search, Sparkles } from 'lucide-react'
import { useEffect, useMemo, useRef, useState } from 'react'
import { useSearchParams } from 'react-router'
import { EmptyState } from '@/components/common/EmptyState'
import { ProjectSelect } from '@/components/layout/ProjectSelect'
import { Button } from '@/components/ui/button'
import { Textarea } from '@/components/ui/textarea'
import { useCurrentProject } from '@/hooks/useCurrentProject'
import { useEventStream } from '@/hooks/useEventStream'
import { useHold } from '@/hooks/useHold'
import { useReplay } from '@/hooks/useReplay'
import { ask, getRun, recentRuns, type RunView } from '@/lib/query'
import { cn } from '@/lib/utils'
import { exampleQuestions } from '@/pages/AskPage'
import { ReportView } from '@/report/ReportView'
import { SlideDeck } from '@/report/SlideDeck'
import { AnswerText } from './Cited'
import { ClarifyCard } from './ClarifyCard'
import { type StageKey, stages } from './flow'
import { RelatedPanel, SourceDrawer } from './RelatedPanel'
import { RenditionTabs, TemplatePicker, toItems } from './Renditions'
import { expandFocus, replayExpanding, replayFrames, replayView, shouldCollapse } from './lanes'
import { QueryFlow } from './QueryFlow'
import { StageDetail } from './StageDetail'

/**
 * 查詢頁：輸入問題 → 流水線即時呈現每個階段（理解、策略、檢索、擴展、關聯、整理、排版）→
 * 需要時以選項反問 → 結果以圖文報告呈現，右側列出關聯的文件、表格、圖片。網址 `?run=` 可分享。
 */
export function QueryPage() {
  const { project } = useCurrentProject()
  const [params, setParams] = useSearchParams()
  const runId = params.get('run')
  const [question, setQuestion] = useState('')
  const [picked, setPicked] = useState<StageKey | null>(null)
  const [openSource, setOpenSource] = useState<number | null>(null)
  /** 報告的另一種呈現（投影片／沉浸式長頁），null＝一般網頁報告 */
  const [deck, setDeck] = useState<'slides' | 'immersive' | null>(null)
  /** 提問時另外要產的範本（可複選；不勾只有自動那份） */
  const [extra, setExtra] = useState<string[]>([])
  const [showExtra, setShowExtra] = useState(false)
  const qc = useQueryClient()

  // 先取一次完整紀錄（已結束的查詢不必等 SSE），進行中的再以 SSE 更新
  const initial = useQuery({ queryKey: ['run', runId], queryFn: () => getRun(runId!), enabled: Boolean(runId) })
  const live = useEventStream<RunView>(
    runId && initial.data?.run.status === 'RUNNING' ? `/api/v1/query-runs/${runId}/events` : null,
    'run',
  )
  const full: RunView | null = live.data && live.data.run.id === runId ? live.data : (initial.data ?? null)
  // 重播：把已完成的查詢還原成逐步進行的樣子，畫面與即時查詢同一套
  const replay = useReplay(full ? replayFrames(full) : 0, 3000)
  const view: RunView | null = full && replay.step != null ? replayView(full, replay.step) : full
  const running = view?.run.status === 'RUNNING'
  const expanding = full != null && replay.step != null && replayExpanding(full, replay.step)
  const pipeline = useMemo(() => (expanding ? expandFocus(stages(view)) : stages(view)), [view, expanding])
  // 沒手動選階段時，自動跟著目前執行中的階段（結束後停在最後完成的）
  const auto = (pipeline.find((p) => p.state === 'running') ?? [...pipeline].reverse().find((p) => p.state === 'done'))?.key as StageKey | undefined
  const stage = (replay.playing ? auto : picked ?? auto) ?? 'analyze'

  useEffect(() => {
    if (full && full.run.status !== 'RUNNING') qc.invalidateQueries({ queryKey: ['runs', project?.id] })
  }, [full?.run.status, project?.id, qc, full])
  // 換查詢就停止重播
  // 跑完收成完成列；只有「這次親眼看著跑完」才自動捲到結果（打開舊紀錄、重播結束都不捲）
  const finished = full != null && full.run.status !== 'RUNNING'
  // 親眼看著跑完時先停留 2 秒（最後一關的動畫看得到）再收成完成列
  const holding = useHold(full?.run.status === 'RUNNING', 2000)
  const collapsed = shouldCollapse({ finished, replaying: replay.playing, picked, holding })
  const prevStatus = useRef<string | undefined>(undefined)
  useEffect(() => {
    const was = prevStatus.current
    prevStatus.current = full?.run.status
    if (was === 'RUNNING' && full && full.run.status !== 'RUNNING') {
      setTimeout(() => document.querySelector('[aria-label="結果"]')?.scrollIntoView({ behavior: 'smooth', block: 'start' }), 2300)
    }
  }, [full?.run.status, full])
  const stopReplay = replay.stop
  useEffect(() => stopReplay(), [runId, stopReplay])

  const history = useQuery({ queryKey: ['runs', project?.id], queryFn: () => recentRuns(project!.id), enabled: Boolean(project) })

  const submit = useMutation({
    mutationFn: (v: { q: string; answers?: Record<string, string> }) => ask(project!.id, v.q, v.answers, toItems(extra)),
    onSuccess: (id) => {
      setPicked(null)
      setParams((p) => {
        const n = new URLSearchParams(p)
        n.set('run', id)
        return n
      })
    },
  })

  const start = (q: string, answers?: Record<string, string>) => {
    if (!project || !q.trim()) return
    submit.mutate({ q: q.trim(), answers })
  }

  const outcome = view?.outcome
  const sources = outcome?.sources ?? []
  const previousAnswers = useMemo(() => {
    try {
      return view?.run.answersJson ? (JSON.parse(view.run.answersJson) as Record<string, string>) : {}
    } catch {
      return {}
    }
  }, [view?.run.answersJson])

  return (
    <div className="mx-auto max-w-7xl space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">詢問</h1>
          <p className="text-sm text-muted-foreground">用自然語言問專案文件，看資料如何被找出、串起、整理成報告。</p>
        </div>
        <ProjectSelect />
      </header>

      <form
        className="relative rounded-2xl border bg-card p-2 shadow-sm focus-within:ring-2 focus-within:ring-ring"
        onSubmit={(e) => {
          e.preventDefault()
          start(question)
        }}
      >
        <Textarea
          value={question}
          onChange={(e) => setQuestion(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault()
              start(question)
            }
          }}
          placeholder="例如：比較臺北市與高雄市家庭雇主有輪替照顧的情形"
          className="min-h-16 resize-none border-0 pr-28 shadow-none focus-visible:ring-0"
          aria-label="問題"
        />
        <Button type="submit" className="absolute right-3 bottom-3" disabled={!question.trim() || submit.isPending || !project}>
          {submit.isPending ? <Loader2 className="size-4 animate-spin" /> : <Search className="size-4" />}
          查詢
        </Button>
      </form>
      <div className="-mt-3 px-1">
        <button type="button" className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground" aria-expanded={showExtra} onClick={() => setShowExtra(!showExtra)}>
          <ChevronDown className={cn('size-3.5 transition-transform', showExtra && 'rotate-180')} />
          輸出樣式：自動{extra.length ? `＋另產 ${extra.length} 份` : ''}
        </button>
        {showExtra && (
          <div className="mt-2 space-y-2 rounded-xl border bg-card p-3" aria-label="輸出樣式">
            <p className="text-xs text-muted-foreground">一定會依問題自動挑一個範本；也可以勾選其他範本，查詢完成後在背景另外產生。</p>
            <TemplatePicker projectId={project?.id ?? null} selected={extra} onChange={setExtra} />
          </div>
        )}
      </div>
      {submit.error && <p className="text-sm text-destructive">送出失敗：{(submit.error as Error).message}</p>}

      <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_18rem]">
        <div className="min-w-0 space-y-6">
          {!runId && (
            <EmptyState icon={<Sparkles className="size-8" />} title="問一個問題開始">
              每個步驟都會即時顯示：找到哪些區塊、擴展到哪些文件、關聯了哪些表格與圖片，最後排成圖文報告。
              {project && (
                <span className="mt-4 flex flex-wrap justify-center gap-2" aria-label="可以這樣問">
                  {exampleQuestions(project.topics).map((q) => (
                    <button key={q} type="button" onClick={() => setQuestion(q)} className="rounded-full border bg-background px-3 py-1 text-sm hover:border-primary/50 hover:bg-muted">
                      {q}
                    </button>
                  ))}
                </span>
              )}
            </EmptyState>
          )}
          {view && (
            <>
              <motion.div initial={{ opacity: 0 }} animate={{ opacity: 1 }} className="flex items-start gap-3">
                <span className="mt-0.5 rounded-full bg-primary px-2.5 py-1 text-xs font-medium text-primary-foreground">問</span>
                <p className="text-lg font-medium">{view.run.question}</p>
              </motion.div>
              <section className={cn('rounded-2xl border bg-card p-4 shadow-xs', running && 'ring-1 ring-primary/30')}>
                <div className="mb-2 flex items-center justify-between gap-2">
                  <h2 className="text-sm font-medium text-muted-foreground">RAG 處理過程</h2>
                  {full && full.run.status !== 'RUNNING' && full.steps.length > 0 && (
                    <Button type="button" size="sm" variant="outline" onClick={() => (replay.playing ? replay.stop() : (setPicked(null), replay.start()))}>
                      <RotateCcw className={cn('size-3.5', replay.playing && 'animate-spin')} />
                      {replay.playing ? '停止重播' : '重播過程'}
                    </Button>
                  )}
                </div>
                <QueryFlow
                  view={view}
                  expanding={expanding}
                  selected={replay.playing ? undefined : stage}
                  onSelect={(k) => { replay.stop(); setPicked(k) }}
                  collapse={{
                    collapsed,
                    doneLabel: outcome?.kind === 'ANSWER'
                      ? `已完成${outcome.citations.length ? `：${outcome.citations.length} 處引用` : ''}，${outcome.report ? '圖文報告' : '回答'}在下方 ↓`
                      : outcome?.kind === 'CLARIFY' ? '需要補充條件，請回答下方的問題 ↓'
                      : view.run.status === 'FAILED' ? '查詢失敗，點關卡看在哪一步' : '已完成，請看下方',
                    onExpand: () => setPicked(auto ?? 'analyze'),
                  }}
                />
                {!collapsed && (
                  <div className="mt-4 border-t pt-4">
                    <StageDetail stage={stage} view={view} />
                  </div>
                )}
              </section>

              <AnimatePresence>
                {outcome?.kind === 'CLARIFY' && outcome.clarification && (
                  <ClarifyCard
                    clarification={outcome.clarification}
                    busy={submit.isPending}
                    onAnswer={(v) => start(view.run.question, { ...previousAnswers, [outcome.clarification!.key]: v })}
                  />
                )}
              </AnimatePresence>

              {view.run.status === 'FAILED' && <p className="rounded-xl border border-destructive/40 bg-destructive/10 p-4 text-sm">查詢失敗：{view.run.error}</p>}

              {outcome?.kind === 'ANSWER' && outcome.answer && (
                <motion.section
                  initial={{ opacity: 0, y: 16 }}
                  animate={{ opacity: 1, y: 0 }}
                  transition={{ duration: 0.4 }}
                  className="grid gap-6 rounded-2xl border bg-card p-5 shadow-sm lg:grid-cols-[minmax(0,1fr)_16rem]"
                  aria-label="結果"
                >
                  <div className="min-w-0">
                    {outcome.support != null && outcome.support < 0.5 && (
                      <p className="mb-3 rounded-lg bg-amber-500/10 px-3 py-2 text-sm text-amber-700 dark:text-amber-400">依據程度較低，請核對引用的來源。</p>
                    )}
                    <RenditionTabs
                      runId={view.run.id}
                      projectId={project?.id ?? null}
                      auto={outcome.report ?? null}
                      autoName={((outcome.report?.elements as Record<string, { props?: { templateName?: string } }> | undefined)?.[outcome.report?.root ?? '']?.props?.templateName) ?? (outcome.report ? '自由版型' : null)}
                    >
                      {(spec) => (
                        <>
                          {spec && (
                            <div className="mb-3 flex justify-end gap-2" aria-label="呈現方式">
                              <Button variant="outline" size="sm" onClick={() => setDeck('slides')}>
                                <Presentation /> 投影片
                              </Button>
                              <Button variant="outline" size="sm" onClick={() => setDeck('immersive')}>
                                <ScrollText /> 長頁
                              </Button>
                            </div>
                          )}
                          {spec && deck && <SlideDeck spec={spec} env={{ sources, onOpen: setOpenSource }} mode={deck} onClose={() => setDeck(null)} />}
                          {spec ? (
                            <ReportView
                              key={JSON.stringify(spec).length + spec.root}
                              spec={spec}
                              env={{ sources, onOpen: setOpenSource }}
                              fallback={<AnswerText text={outcome.answer!} sources={sources} onOpen={setOpenSource} />}
                            />
                          ) : (
                            <AnswerText text={outcome.answer!} sources={sources} onOpen={setOpenSource} />
                          )}
                        </>
                      )}
                    </RenditionTabs>
                  </div>
                  {sources.length > 0 && <RelatedPanel sources={sources} onOpen={setOpenSource} />}
                </motion.section>
              )}
            </>
          )}
        </div>

        <aside className="space-y-2" aria-label="最近的查詢">
          <h2 className="flex items-center gap-1.5 text-sm font-medium text-muted-foreground">
            <History className="size-4" /> 最近的查詢
          </h2>
          <ul className="space-y-1">
            {(history.data ?? []).slice(0, 15).map((r) => (
              <li key={r.id}>
                <button
                  type="button"
                  onClick={() => {
                    setPicked(null)
                    setParams((p) => {
                      const n = new URLSearchParams(p)
                      n.set('run', r.id)
                      return n
                    })
                  }}
                  className={cn('w-full rounded-lg px-3 py-2 text-left text-sm hover:bg-muted', r.id === runId && 'bg-muted')}
                >
                  <span className="line-clamp-2">{r.question}</span>
                  <span className="text-xs text-muted-foreground">
                    {{ ANSWERED: '已回答', CLARIFY: '待補充', RUNNING: '執行中', FAILED: '失敗' }[r.status] ?? r.status}・
                    {new Date(r.createdAt).toLocaleString()}
                  </span>
                </button>
              </li>
            ))}
          </ul>
        </aside>
      </div>

      <SourceDrawer source={sources.find((s) => s.n === openSource) ?? null} projectId={project?.id} onClose={() => setOpenSource(null)} />
    </div>
  )
}
