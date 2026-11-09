import { defineRegistry } from '@json-render/react'
import { useQuery } from '@tanstack/react-query'
import { motion } from 'framer-motion'
import { AlertTriangle, Info } from 'lucide-react'
import { useContext } from 'react'
import { CiteChip, Cited } from '@/features/query/Cited'
import { figures } from '@/lib/query'
import { cn } from '@/lib/utils'
import { catalog } from './catalog'
import * as Extra from './extraComponents'
import { ReportContext } from './reportContext'
import { ChartView } from './ChartView'

export { ReportContext, type ReportEnv } from './reportContext'

/** 元件依序淡入（第一層延遲一點，營造「逐步排版」的感覺）。 */
function Appear({ children, className }: { children: React.ReactNode; className?: string }) {
  return (
    <motion.div initial={{ opacity: 0, y: 10 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.35 }} className={className}>
      {children}
    </motion.div>
  )
}

/** 來源編號列（圖表、表格下方）。 */
function SourceLine({ ns }: { ns: number[] }) {
  const { sources, onOpen } = useContext(ReportContext)
  const byN = new Map(sources.map((s) => [s.n, s]))
  return (
    <p className="mt-2 text-xs text-muted-foreground">
      資料來源：
      {ns.map((n) => (
        <CiteChip key={n} n={n} source={byN.get(n)} onOpen={onOpen} />
      ))}
      {ns.map((n) => byN.get(n)).filter(Boolean).map((s) => ` ${s!.sourceName} p.${s!.pageFrom}`).join('、')}
    </p>
  )
}

/** 只有引用徽章（空間小的卡片用；滑過顯示文件與頁碼）。 */
function SourceChips({ ns }: { ns: number[] }) {
  const { sources, onOpen } = useContext(ReportContext)
  const byN = new Map(sources.map((s) => [s.n, s]))
  return (
    <p className="mt-1 text-xs text-muted-foreground">
      來源
      {ns.map((n) => (
        <CiteChip key={n} n={n} source={byN.get(n)} onOpen={onOpen} />
      ))}
    </p>
  )
}

/** 引用圖片切塊的原圖。 */
function FigureImage({ n, caption }: { n: number; caption: string | null }) {
  const { sources } = useContext(ReportContext)
  const s = sources.find((x) => x.n === n)
  const { data } = useQuery({
    queryKey: ['figures', s?.documentId, s?.blockIds],
    queryFn: () => figures(s!.documentId!, s!.blockIds),
    enabled: Boolean(s?.documentId && s.blockIds.length),
  })
  const img = data?.[0]
  return (
    <figure className="overflow-hidden rounded-xl border bg-muted/30">
      {img ? <img src={img.imageUrl} alt={caption ?? img.caption ?? ''} className="mx-auto max-h-96 object-contain" loading="lazy" /> : <div className="h-40 animate-pulse bg-muted" />}
      <figcaption className="border-t px-3 py-2 text-xs text-muted-foreground">
        {caption ?? img?.caption ?? ''} <SourceLine ns={[n]} />
      </figcaption>
    </figure>
  )
}

/** 元件實作（json-render registry）。 */
export const { registry } = defineRegistry(catalog, {
  components: {
    // 2026-11-10 新增的 16 種元件（extraComponents.tsx）
    Columns: Extra.Columns,
    Slide: Extra.Slide,
    Divider: Extra.Divider,
    Highlights: Extra.Highlights,
    Quote: Extra.Quote,
    Steps: Extra.Steps,
    Footnote: Extra.Footnote,
    Delta: Extra.Delta,
    Gauge: Extra.Gauge,
    Ranking: Extra.Ranking,
    Progress: Extra.Progress,
    Heatmap: Extra.Heatmap,
    RegionMap: Extra.RegionMap,
    Comparison: Extra.Comparison,
    Timeline: Extra.Timeline,
    SourceList: Extra.SourceList,
    Report: ({ props, children }) => {
      const { sources, onOpen } = useContext(ReportContext)
      return (
        <article className="space-y-6">
          <header className="space-y-2">
            <h2 className="flex flex-wrap items-center gap-2 text-xl font-semibold tracking-tight">
              {props.title}
              {props.templateName && (
                <span className="rounded-full border border-primary/40 bg-primary/5 px-2 py-0.5 text-xs font-medium text-primary" title={`樣板：${props.template ?? ''}`}>
                  版型：{props.templateName}
                </span>
              )}
            </h2>
            {props.summary && (
              <p className="rounded-xl border-l-4 border-primary bg-primary/5 px-4 py-3 leading-relaxed">
                <Cited text={props.summary} sources={sources} onOpen={onOpen} />
              </p>
            )}
          </header>
          {children}
        </article>
      )
    },
    Section: ({ props, children }) => {
      const { mode } = useContext(ReportContext)
      // 投影片／長頁：標題由頁面畫，這裡只排內容
      if (mode && mode !== 'report') return <div className="grid gap-5">{children}</div>
      return (
      <Appear>
        <section className="space-y-3">
          <h3 className="flex items-center gap-2 text-base font-semibold">
            <span className="h-4 w-1 rounded-full bg-primary" />
            {props.title}
          </h3>
          <div className="grid gap-4">{children}</div>
        </section>
      </Appear>
      )
    },
    Paragraph: ({ props }) => {
      const { sources, onOpen } = useContext(ReportContext)
      return (
        <p className="leading-relaxed whitespace-pre-line">
          <Cited text={props.text} sources={sources} onOpen={onOpen} />
        </p>
      )
    },
    KeyFigures: ({ props }) => (
      <div className="grid grid-cols-2 gap-3 md:grid-cols-4">
        {props.items.map((it, i) => (
          <motion.div
            key={i}
            initial={{ opacity: 0, scale: 0.94 }}
            animate={{ opacity: 1, scale: 1 }}
            transition={{ delay: i * 0.08 }}
            className="rounded-xl border bg-gradient-to-br from-card to-muted/40 p-4"
          >
            <p className="text-xs text-muted-foreground">{it.label}</p>
            <p className="mt-1 text-2xl font-semibold tabular-nums">
              {Number(it.value).toLocaleString()}
              {it.unit && <span className="ml-1 text-sm font-normal text-muted-foreground">{it.unit}</span>}
            </p>
            <SourceChips ns={[it.source]} />
          </motion.div>
        ))}
      </div>
    ),
    Chart: ({ props }) => (
      <div className="rounded-xl border bg-card p-4">
        <p className="mb-2 text-sm font-medium">{props.title}</p>
        <ChartView chart={props} />
        <SourceLine ns={props.source} />
      </div>
    ),
    DataTable: ({ props }) => (
      <div className="overflow-hidden rounded-xl border">
        <p className="border-b bg-muted/40 px-4 py-2 text-sm font-medium">{props.title}</p>
        <div className="overflow-x-auto">
          <table className="w-full text-sm">
            <thead>
              <tr>
                {props.columns.map((c) => (
                  <th key={c} className="px-4 py-2 text-left font-medium whitespace-nowrap text-muted-foreground">
                    {c}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {props.rows.map((r, i) => (
                <tr key={i} className="border-t">
                  {r.map((cell, j) => (
                    <td key={j} className={cn('px-4 py-2', j === 0 && 'whitespace-nowrap', /^[-\d.,%]+$/.test(cell) && 'text-right tabular-nums')}>
                      {cell}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <div className="px-4 pb-2">
          <SourceLine ns={props.source} />
        </div>
      </div>
    ),
    Figure: ({ props }) => <FigureImage n={props.source} caption={props.caption} />,
    Callout: ({ props }) => {
      const { sources, onOpen } = useContext(ReportContext)
      const warn = props.tone === 'warn'
      const Icon = warn ? AlertTriangle : Info
      return (
        <div className={cn('flex gap-3 rounded-xl border px-4 py-3 text-sm', warn ? 'border-amber-500/40 bg-amber-500/10' : 'border-sky-500/30 bg-sky-500/10')}>
          <Icon className={cn('mt-0.5 size-4 shrink-0', warn ? 'text-amber-600' : 'text-sky-600')} />
          <p>
            <Cited text={props.text} sources={sources} onOpen={onOpen} />
          </p>
        </div>
      )
    },
  },
})
