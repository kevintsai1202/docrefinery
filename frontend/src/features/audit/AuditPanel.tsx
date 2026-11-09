import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { motion } from 'framer-motion'
import { ChevronLeft, ChevronRight, ChevronsLeft, ChevronsRight, ExternalLink, Loader2, RefreshCw, ShieldCheck } from 'lucide-react'
import { useState } from 'react'
import { EmptyState } from '@/components/common/EmptyState'
import { Button } from '@/components/ui/button'
import { adoptFinding, audit, causeLabel, crossTable, type Finding, LLM_VERDICTS, parseDetail, parseSuggest, reviewFinding, runAudit, auditSummary, STATUSES } from '@/lib/insight'
import { viewerUrl } from '@/lib/query'
import { cn } from '@/lib/utils'

/** 狀態篩選（全部＝空字串）。 */
const FILTERS: [string, string][] = [...Object.entries(STATUSES), ['', '全部']]

/** 每頁筆數（後端一次回全部，前端分頁）。 */
const PAGE_SIZE = 50

/** 覆核動作：改成哪個狀態、按鈕文字（不顯示目前狀態那一顆）。 */
const ACTIONS: [string, string][] = [
  ['CONFIRMED', '確認錯誤'],
  ['DISMISSED', '排除'],
  ['OPEN', '改回待覆核'],
]

/** 原因的配色：解析錯誤與細項不全較需注意。 */
const CAUSE_TONE: Record<string, string> = {
  PARSE_ERROR: 'bg-red-500/10 text-red-700 dark:text-red-300',
  INCOMPLETE: 'bg-amber-500/10 text-amber-700 dark:text-amber-300',
  ROUNDING: 'bg-emerald-500/10 text-emerald-700 dark:text-emerald-300',
  SOURCE_AS_IS: 'bg-sky-500/10 text-sky-700 dark:text-sky-300',
  NOT_A_SUM: 'bg-slate-500/10 text-slate-700 dark:text-slate-300',
}

/**
 * 稽核面板（表內加總一致性）：合計格應等於細項加總（容許四捨五入），不符的由 Jev 判斷原因，
 * 判為解析錯誤或信心不足的留待覆核。可依狀態篩選、展開細項、人工覆核、立即重跑；下方列出跨表數值差異（參考用）。
 */
export function AuditPanel({ projectId }: { projectId: string }) {
  const client = useQueryClient()
  const [status, setStatus] = useState('OPEN')
  /** 目前頁（0 起算）；換狀態時回第一頁。 */
  const [page, setPage] = useState(0)
  /** 重跑或覆核的結果訊息。 */
  const [message, setMessage] = useState<string | null>(null)

  const list = useQuery({ queryKey: ['audit', projectId, status], queryFn: () => audit(projectId, status) })
  const cross = useQuery({ queryKey: ['audit-cross', projectId], queryFn: () => crossTable(projectId) })
  const refresh = () => client.invalidateQueries({ queryKey: ['audit', projectId] })

  const review = useMutation({
    mutationFn: ({ id, to }: { id: string; to: string }) => reviewFinding(id, to),
    onSuccess: () => {
      setMessage('已更新')
      refresh()
    },
    onError: (e) => setMessage(`更新失敗：${e.message}`),
  })
  const adopt = useMutation({
    mutationFn: (id: string) => adoptFinding(id),
    onSuccess: (r) => {
      setMessage(`已採用修正，更新 ${r.updated} 筆數值`)
      refresh()
    },
    onError: (e) => setMessage(`採用失敗：${e.message}`),
  })
  const run = useMutation({
    mutationFn: () => runAudit(projectId),
    onMutate: () => setMessage('稽核中…（判斷原因需要一點時間）'),
    onSuccess: (r) => {
      setMessage(`完成：${r.tables} 張表、${r.findings} 筆發現、新判斷 ${r.judged} 筆`)
      refresh()
      client.invalidateQueries({ queryKey: ['audit-cross', projectId] })
    },
    onError: (e) => setMessage(`稽核失敗：${e.message}`),
  })

  return (
    <div className="space-y-6">
      <section className="space-y-4 rounded-2xl border bg-card p-5">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-1">
            <h2 className="flex items-center gap-2 text-lg font-semibold">
              <ShieldCheck className="size-5 text-primary" /> 表內加總一致性
            </h2>
            <p className="max-w-3xl text-sm text-muted-foreground">
              合計格應等於細項加總（容許四捨五入）。不符的由 Jev 判斷原因，判為解析錯誤或信心不足的留待覆核。資料變動後會自動重跑。
            </p>
          </div>
          <Button onClick={() => run.mutate()} disabled={run.isPending}>
            {run.isPending ? <Loader2 className="size-4 animate-spin" /> : <RefreshCw className="size-4" />}
            立即重跑
          </Button>
        </div>
        <div className="flex flex-wrap items-center gap-3">
          <div className="flex gap-1 rounded-lg bg-muted p-1" role="group" aria-label="狀態篩選">
            {FILTERS.map(([value, label]) => (
              <button
                key={value || 'all'}
                type="button"
                onClick={() => {
                  setStatus(value)
                  setPage(0)
                }}
                aria-pressed={status === value}
                className={cn(
                  'rounded-md px-3 py-1 text-sm text-muted-foreground transition-colors',
                  status === value && 'bg-background font-medium text-foreground shadow-sm',
                )}
              >
                {label}
                {value && list.data?.counts[value] != null && <span className="ml-1 text-xs tabular-nums">{list.data.counts[value]}</span>}
              </button>
            ))}
          </div>
          {list.data && <span className="text-sm text-muted-foreground">{auditSummary(list.data.run, list.data.counts)}</span>}
        </div>
        {message && (
          <p role="status" className="rounded-lg bg-primary/5 px-3 py-2 text-sm text-primary">
            {message}
          </p>
        )}

        {list.isPending ? (
          <p className="text-sm text-muted-foreground">載入中…</p>
        ) : list.isError ? (
          <p className="text-sm text-destructive">載入失敗：{list.error.message}</p>
        ) : list.data.findings.length === 0 ? (
          <EmptyState icon={<ShieldCheck className="size-8" />} title="沒有這個狀態的發現" />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead className="text-left text-xs text-muted-foreground">
                <tr className="border-b">
                  <th className="py-2 pr-3 font-medium">文件</th>
                  <th className="py-2 pr-3 font-medium">頁</th>
                  <th className="py-2 pr-3 font-medium">表名與細項</th>
                  <th className="py-2 pr-3 text-right font-medium">合計</th>
                  <th className="py-2 pr-3 text-right font-medium">細項加總</th>
                  <th className="py-2 pr-3 text-right font-medium">差</th>
                  <th className="py-2 pr-3 font-medium">原因判斷</th>
                  <th className="py-2 font-medium">覆核</th>
                </tr>
              </thead>
              <tbody>
                {list.data.findings.slice(page * PAGE_SIZE, (page + 1) * PAGE_SIZE).map((f, i) => (
                  <FindingRow key={f.id} finding={f} index={i} onReview={(to) => review.mutate({ id: f.id, to })} onAdopt={() => adopt.mutate(f.id)} busy={review.isPending || adopt.isPending} />
                ))}
              </tbody>
            </table>
            <Pager page={page} total={list.data.findings.length} onPage={setPage} />
          </div>
        )}
      </section>

      <section className="space-y-3 rounded-2xl border bg-card p-5">
        <h3 className="font-semibold">跨表數值差異（參考）</h3>
        <p className="text-sm text-muted-foreground">同一指標、期間、維度在不同文件數值不同；可能是修正版或口徑不同，不一定是錯誤。</p>
        <div className="overflow-x-auto">
          <table className="w-full text-sm">
            <thead className="text-left text-xs text-muted-foreground">
              <tr className="border-b">
                <th className="py-2 pr-3 font-medium">指標</th>
                <th className="py-2 pr-3 font-medium">期間</th>
                <th className="py-2 pr-3 font-medium">維度</th>
                <th className="py-2 pr-3 font-medium">數值</th>
                <th className="py-2 text-right font-medium">文件數</th>
              </tr>
            </thead>
            <tbody>
              {cross.data?.length === 0 && (
                <tr>
                  <td colSpan={5} className="py-3 text-muted-foreground">
                    沒有
                  </td>
                </tr>
              )}
              {cross.data?.map((r, i) => (
                <tr key={i} className="border-b last:border-0">
                  <td className="py-2 pr-3">{r.indicator}</td>
                  <td className="py-2 pr-3">{r.period}</td>
                  <td className="py-2 pr-3 text-xs text-muted-foreground">{r.dimensions}</td>
                  <td className="py-2 pr-3 tabular-nums">
                    {r.values}
                    {r.std_unit ? ` ${r.std_unit}` : ''}
                  </td>
                  <td className="py-2 text-right tabular-nums">{r.documents}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  )
}

/** 一筆發現：文件（開原檔）、頁、表名與可展開的細項、合計、加總、差、原因、覆核按鈕。 */
function FindingRow({ finding: f, index, onReview, onAdopt, busy }: { finding: Finding; index: number; onReview: (to: string) => void; onAdopt: () => void; busy: boolean }) {
  const [open, setOpen] = useState(false)
  const d = parseDetail(f.detail)
  return (
    <motion.tr
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ delay: Math.min(index, 12) * 0.03 }}
      className="border-b align-top last:border-0"
    >
      <td className="py-2 pr-3">
        <a href={viewerUrl(f.documentId, f.pageNo)} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-primary hover:underline">
          {f.sourceName}
          <ExternalLink className="size-3" />
        </a>
      </td>
      <td className="py-2 pr-3 tabular-nums">{f.pageNo}</td>
      <td className="py-2 pr-3">
        <p>{f.title || '（無表名）'}</p>
        {d && (
          <>
            <button type="button" onClick={() => setOpen((o) => !o)} className="mt-0.5 inline-flex items-center gap-0.5 text-xs text-muted-foreground hover:text-foreground">
              <ChevronRight className={cn('size-3 transition-transform', open && 'rotate-90')} />
              {d.totalLabel}（{f.axis === 'ROW' ? '往下加' : '往右加'}，{d.parts.length} 項）
            </button>
            {open && (
              <ul className="mt-1 space-y-0.5 border-l pl-3 text-xs text-muted-foreground">
                {d.parts.map((p, i) => (
                  <li key={i}>
                    {p.label}：<span className="tabular-nums">{String(p.value)}</span>
                  </li>
                ))}
              </ul>
            )}
          </>
        )}
      </td>
      <td className="py-2 pr-3 text-right tabular-nums">{d ? String(d.total) : '—'}</td>
      <td className="py-2 pr-3 text-right tabular-nums">{d ? String(d.sum) : '—'}</td>
      <td className="py-2 pr-3 text-right font-medium text-red-600 tabular-nums dark:text-red-400">{d ? String(d.diff) : '—'}</td>
      <td className="py-2 pr-3">
        <span className={cn('rounded-full px-2 py-0.5 text-xs', f.cause ? CAUSE_TONE[f.cause] : 'bg-muted text-muted-foreground')}>
          {causeLabel(f.cause, f.confidence)}
        </span>
        {f.llmVerdict && <LlmVerdict finding={f} parts={d ? [{ label: d.totalLabel, value: d.total }, ...d.parts] : []} onAdopt={onAdopt} busy={busy} />}
      </td>
      <td className="py-2">
        <p className="mb-1 text-xs text-muted-foreground">{STATUSES[f.status] ?? f.status}</p>
        <div className="flex flex-wrap gap-1">
          {ACTIONS.filter(([to]) => to !== f.status).map(([to, label]) => (
            <Button key={to} size="sm" variant={to === 'CONFIRMED' ? 'destructive' : 'outline'} disabled={busy} onClick={() => onReview(to)}>
              {label}
            </Button>
          ))}
        </div>
      </td>
    </motion.tr>
  )
}

/**
 * LLM 看原表的確認結果：結論、理由；解析錯誤時列出「原值 → 建議值」與「採用修正」（人工按了才寫回資料）。
 */
function LlmVerdict({ finding: f, parts, onAdopt, busy }: { finding: Finding; parts: { label: string; value: number | string }[]; onAdopt: () => void; busy: boolean }) {
  const fixes = parseSuggest(f.llmSuggest)
  return (
    <div className="mt-1.5 space-y-1 rounded-lg border border-dashed p-2 text-xs">
      <p className="font-medium">LLM 看原表：{LLM_VERDICTS[f.llmVerdict ?? ''] ?? f.llmVerdict}</p>
      {f.llmReason && <p className="text-muted-foreground">{f.llmReason}</p>}
      {f.llmVerdict === 'PARSE_ERROR' && fixes.length > 0 && (
        <>
          <ul className="tabular-nums">
            {fixes.map((c) => (
              <li key={c.label}>{`${c.label}：${String(parts.find((p) => p.label === c.label)?.value ?? '?')} → ${c.value}`}</li>
            ))}
          </ul>
          {f.status === 'OPEN' && (
            <Button size="sm" variant="outline" disabled={busy} onClick={onAdopt}>
              採用修正
            </Button>
          )}
        </>
      )}
    </div>
  )
}

/** 分頁列：第一頁、上一頁、目前頁數與總筆數、下一頁、最後一頁；只有一頁時不顯示。覆核後筆數變少時頁碼自動收回。 */
function Pager({ page, total, onPage }: { page: number; total: number; onPage: (p: number) => void }) {
  const pages = Math.max(1, Math.ceil(total / PAGE_SIZE))
  const current = Math.min(page, pages - 1)
  if (current !== page) queueMicrotask(() => onPage(current))
  if (pages <= 1) return null
  const btn = (label: string, to: number, Icon: typeof ChevronLeft) => (
    <Button variant="outline" size="icon" aria-label={label} title={label} disabled={to < 0 || to >= pages || to === current} onClick={() => onPage(to)}>
      <Icon className="size-4" />
    </Button>
  )
  return (
    <nav className="flex items-center justify-end gap-1 pt-3" aria-label="分頁">
      {btn('第一頁', 0, ChevronsLeft)}
      {btn('上一頁', current - 1, ChevronLeft)}
      <span className="px-2 text-sm text-muted-foreground tabular-nums">
        第 {current + 1}／{pages} 頁，共 {total} 筆
      </span>
      {btn('下一頁', current + 1, ChevronRight)}
      {btn('最後一頁', pages - 1, ChevronsRight)}
    </nav>
  )
}
