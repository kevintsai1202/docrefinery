import { motion } from 'framer-motion'
import { ArrowDownRight, ArrowRight, ArrowUpRight, Quote as QuoteIcon, Sparkles } from 'lucide-react'
import { type ReactNode, useContext } from 'react'
import { CiteChip, Cited } from '@/features/query/Cited'
import { cn } from '@/lib/utils'
import { ReportContext } from './reportContext'

/**
 * 2026-11-10 新增的 16 種報告元件畫面（版面、文字、數字、熱度表、縣市地圖、對照、時間軸、來源清單）。
 * 顏色只用主題變數（日間、夜間皆可）；差額、百分比由畫面計算，資料只給原始數值。
 */

type P<T> = { props: T; children?: ReactNode }

/** 數值顯示（千分位＋單位）。 */
function fmt(v: number | null | undefined, unit?: string | null): string {
  if (v == null) return '—'
  return `${v.toLocaleString()}${unit ?? ''}`
}

/** 引用徽章列。 */
function Chips({ ns }: { ns: number[] }) {
  const { sources, onOpen } = useContext(ReportContext)
  const byN = new Map(sources.map((s) => [s.n, s]))
  return (
    <span className="text-xs text-muted-foreground">
      來源
      {ns.map((n) => <CiteChip key={n} n={n} source={byN.get(n)} onOpen={onOpen} />)}
    </span>
  )
}

/** 帶〔n〕的文字。 */
function Text({ text }: { text: string }) {
  const { sources, onOpen } = useContext(ReportContext)
  return <Cited text={text} sources={sources} onOpen={onOpen} />
}

/** 卡片外框。 */
function Card({ title, children, className }: { title?: string | null; children: ReactNode; className?: string }) {
  return (
    <motion.div initial={{ opacity: 0, y: 10 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.35 }} className={cn('rounded-xl border bg-card p-4', className)}>
      {title && <h4 className="mb-3 text-sm font-medium">{title}</h4>}
      {children}
    </motion.div>
  )
}

// ───── 版面 ─────
export const Columns = ({ props, children }: P<{ count: number }>) => (
  <div className={cn('grid gap-4', props.count === 3 ? 'md:grid-cols-3' : 'md:grid-cols-2')}>{children}</div>
)

export const Slide = ({ props, children }: P<{ title: string | null; layout: string; transition: string }>) => {
  const { mode } = useContext(ReportContext)
  const grid = cn('grid gap-5', props.layout === 'two-column' && 'md:grid-cols-2', props.layout === 'figures' && 'sm:grid-cols-3')
  // 投影片／長頁：標題由頁面畫，這裡只排版型
  if (mode && mode !== 'report') return <div className={grid} data-layout={props.layout}>{children}</div>
  return (
    <section className="space-y-3 rounded-2xl border bg-card p-5 shadow-xs" data-layout={props.layout}>
      {props.title && <h3 className="text-lg font-semibold">{props.title}</h3>}
      <div className={cn(props.layout === 'two-column' && 'grid gap-4 md:grid-cols-2', props.layout === 'figures' && 'grid gap-3 sm:grid-cols-3')}>{children}</div>
    </section>
  )
}

export const Divider = () => <hr className="my-2 border-dashed" />

// ───── 文字 ─────
export const Highlights = ({ props }: P<{ items: { title: string; text: string }[] }>) => (
  <ul className="grid gap-3 sm:grid-cols-2">
    {props.items.map((it, i) => (
      <motion.li key={i} initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: i * 0.08 }} className="flex gap-3 rounded-xl border bg-card p-3">
        <Sparkles className="mt-0.5 size-4 shrink-0 text-primary" />
        <span>
          <span className="block font-medium">{it.title}</span>
          <span className="text-sm text-muted-foreground"><Text text={it.text} /></span>
        </span>
      </motion.li>
    ))}
  </ul>
)

export const Quote = ({ props }: P<{ text: string; source: number }>) => (
  <blockquote className="relative rounded-xl border-l-4 border-primary bg-primary/5 px-5 py-4">
    <QuoteIcon className="absolute top-3 right-3 size-5 text-primary/40" />
    <p className="text-base leading-relaxed">{props.text}</p>
    <Chips ns={[props.source]} />
  </blockquote>
)

export const Steps = ({ props }: P<{ items: { title: string; text: string }[] }>) => (
  <ol className="space-y-3">
    {props.items.map((it, i) => (
      <li key={i} className="flex gap-3">
        <span className="flex size-7 shrink-0 items-center justify-center rounded-full bg-primary text-sm font-semibold text-primary-foreground">{i + 1}</span>
        <span>
          <span className="block font-medium">{it.title}</span>
          <span className="text-sm text-muted-foreground"><Text text={it.text} /></span>
        </span>
      </li>
    ))}
  </ol>
)

export const Footnote = ({ props }: P<{ text: string }>) => <p className="text-xs text-muted-foreground">{props.text}</p>

// ───── 數字 ─────
export const Delta = ({ props }: P<{ label: string; before: { label: string; value: number }; after: { label: string; value: number }; unit: string | null; source: number }>) => {
  const diff = props.after.value - props.before.value
  const pct = props.unit === '%' ? '個百分點' : props.unit ?? ''
  const Icon = diff > 0 ? ArrowUpRight : diff < 0 ? ArrowDownRight : ArrowRight
  const tone = diff > 0 ? 'text-[var(--scene-ok)]' : diff < 0 ? 'text-[var(--scene-bad)]' : 'text-muted-foreground'
  return (
    <Card>
      <p className="text-sm text-muted-foreground">{props.label}</p>
      <div className="mt-1 flex flex-wrap items-end gap-3">
        <span className="text-muted-foreground"><span className="text-xs">{props.before.label}</span> <span className="text-xl tabular-nums">{fmt(props.before.value, props.unit)}</span></span>
        <ArrowRight className="mb-1 size-4 text-muted-foreground" />
        <span><span className="text-xs text-muted-foreground">{props.after.label}</span> <span className="text-3xl font-semibold tabular-nums">{fmt(props.after.value, props.unit)}</span></span>
        <span className={cn('mb-1 inline-flex items-center gap-0.5 text-sm font-medium tabular-nums', tone)}>
          <Icon className="size-4" />
          {diff > 0 ? '+' : ''}{Number(diff.toFixed(2)).toLocaleString()} {pct}
        </span>
      </div>
      <Chips ns={[props.source]} />
    </Card>
  )
}

export const Gauge = ({ props }: P<{ label: string; value: number; max: number; unit: string | null; source: number }>) => {
  const ratio = Math.max(0, Math.min(1, props.max ? props.value / props.max : 0))
  const c = 2 * Math.PI * 42
  return (
    <Card className="flex items-center gap-4">
      <svg viewBox="0 0 100 100" className="size-24 shrink-0 -rotate-90">
        <circle cx="50" cy="50" r="42" fill="none" stroke="var(--muted)" strokeWidth="10" />
        <motion.circle cx="50" cy="50" r="42" fill="none" stroke="var(--primary)" strokeWidth="10" strokeLinecap="round" strokeDasharray={c}
          initial={{ strokeDashoffset: c }} animate={{ strokeDashoffset: c * (1 - ratio) }} transition={{ duration: 1, ease: 'easeOut' }} />
      </svg>
      <div>
        <p className="text-sm text-muted-foreground">{props.label}</p>
        <p className="text-3xl font-semibold tabular-nums">{fmt(props.value, props.unit)}</p>
        <Chips ns={[props.source]} />
      </div>
    </Card>
  )
}

export const Ranking = ({ props }: P<{ title: string; unit: string | null; items: { label: string; value: number }[]; source: number[] }>) => {
  const items = [...props.items].sort((a, b) => b.value - a.value)
  const max = Math.max(...items.map((i) => i.value), 1)
  return (
    <Card title={props.title}>
      <ol className="space-y-2">
        {items.map((it, i) => (
          <li key={it.label} className="flex items-center gap-3">
            <span className={cn('flex size-6 shrink-0 items-center justify-center rounded-full text-xs font-semibold', i < 3 ? 'bg-primary text-primary-foreground' : 'bg-muted text-muted-foreground')}>{i + 1}</span>
            <span className="w-24 shrink-0 truncate text-sm">{it.label}</span>
            <span className="relative h-3 flex-1 rounded-full bg-muted">
              <motion.span className="absolute inset-y-0 left-0 rounded-full bg-primary" initial={{ width: 0 }} animate={{ width: `${(it.value / max) * 100}%` }} transition={{ delay: i * 0.05, duration: 0.6 }} />
            </span>
            <span className="w-20 shrink-0 text-right text-sm tabular-nums">{fmt(it.value, props.unit)}</span>
          </li>
        ))}
      </ol>
      <div className="mt-2"><Chips ns={props.source} /></div>
    </Card>
  )
}

export const Progress = ({ props }: P<{ title: string; unit: string | null; max: number; items: { label: string; value: number }[]; source: number[] }>) => (
  <Card title={props.title}>
    <ul className="space-y-3">
      {props.items.map((it, i) => (
        <li key={it.label}>
          <div className="mb-1 flex justify-between text-sm"><span>{it.label}</span><span className="tabular-nums">{fmt(it.value, props.unit)}</span></div>
          <div className="h-2.5 rounded-full bg-muted">
            <motion.div className="h-full rounded-full bg-[var(--scene-accent)]" initial={{ width: 0 }} animate={{ width: `${Math.min(100, (it.value / (props.max || 100)) * 100)}%` }} transition={{ delay: i * 0.06, duration: 0.6 }} />
          </div>
        </li>
      ))}
    </ul>
    <div className="mt-2"><Chips ns={props.source} /></div>
  </Card>
)

// ───── 熱度表、縣市地圖 ─────
export const Heatmap = ({ props }: P<{ title: string; unit: string | null; rows: string[]; columns: string[]; values: (number | null)[][]; source: number[] }>) => {
  const all = props.values.flat().filter((v): v is number => v != null)
  const lo = Math.min(...all)
  const hi = Math.max(...all)
  return (
    <Card title={props.title}>
      <div className="overflow-x-auto">
        <table className="w-full border-separate border-spacing-1 text-sm">
          <thead><tr><th />{props.columns.map((c) => <th key={c} className="px-2 text-xs font-medium text-muted-foreground">{c}</th>)}</tr></thead>
          <tbody>
            {props.rows.map((r, i) => (
              <tr key={r}>
                <th className="pr-2 text-left text-xs font-medium whitespace-nowrap text-muted-foreground">{r}</th>
                {props.columns.map((c, j) => {
                  const v = props.values[i]?.[j] ?? null
                  const t = v == null || hi === lo ? 0.15 : 0.15 + 0.75 * ((v - lo) / (hi - lo))
                  return (
                    <td key={c} className="rounded-md px-2 py-2 text-center tabular-nums" style={{ background: `color-mix(in oklch, var(--primary) ${Math.round(t * 100)}%, transparent)` }}>
                      {fmt(v, props.unit)}
                    </td>
                  )
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="mt-2"><Chips ns={props.source} /></div>
    </Card>
  )
}

/** 臺灣 22 縣市方格位置（欄, 列）：不需地圖資料，比例不精確但一眼看得出南北東西。 */
const TILES: Record<string, [number, number]> = {
  連江縣: [0, 0], 臺北市: [3, 0], 基隆市: [4, 0],
  新竹市: [1, 1], 桃園市: [2, 1], 新北市: [3, 1],
  新竹縣: [2, 2], 宜蘭縣: [4, 2], 金門縣: [0, 3],
  苗栗縣: [1, 3], 臺中市: [2, 3], 花蓮縣: [3, 3],
  彰化縣: [1, 4], 南投縣: [2, 4], 澎湖縣: [0, 5],
  雲林縣: [1, 5], 嘉義縣: [2, 5], 臺東縣: [3, 5],
  嘉義市: [1, 6], 臺南市: [1, 7], 高雄市: [2, 7], 屏東縣: [2, 8],
}

/** 縣市名稱正規化：台→臺，補「縣／市」（例如「台中」→「臺中市」）。 */
export function normalizeRegion(name: string): string {
  const s = name.replace(/台/g, '臺').trim()
  if (TILES[s]) return s
  return Object.keys(TILES).find((k) => k.startsWith(s)) ?? s
}

export const RegionMap = ({ props }: P<{ title: string; unit: string | null; items: { region: string; value: number }[]; source: number[] }>) => {
  const values = new Map(props.items.map((it) => [normalizeRegion(it.region), it.value]))
  const vs = [...values.values()]
  const lo = Math.min(...vs)
  const hi = Math.max(...vs)
  return (
    <Card title={props.title}>
      <div className="grid w-fit gap-1" style={{ gridTemplateColumns: 'repeat(5, 3.5rem)', gridTemplateRows: 'repeat(9, 2.6rem)' }} role="img" aria-label={props.title}>
        {Object.entries(TILES).map(([name, [c, r]]) => {
          const v = values.get(name)
          const t = v == null ? 0 : hi === lo ? 0.6 : 0.2 + 0.7 * ((v - lo) / (hi - lo))
          return (
            <div key={name} title={`${name}：${fmt(v, props.unit)}`} className={cn('flex flex-col items-center justify-center rounded-md border text-[10px] leading-tight', v == null && 'border-dashed text-muted-foreground')}
              style={{ gridColumn: c + 1, gridRow: r + 1, background: v == null ? undefined : `color-mix(in oklch, var(--primary) ${Math.round(t * 100)}%, transparent)` }}>
              <span>{name.slice(0, 2)}</span>
              {v != null && <span className="font-semibold tabular-nums">{v.toLocaleString()}</span>}
            </div>
          )
        })}
      </div>
      <div className="mt-2"><Chips ns={props.source} /></div>
    </Card>
  )
}

// ───── 對照、時間軸、來源 ─────
export const Comparison = ({ props }: P<{ left: { title: string; points: string[] }; right: { title: string; points: string[] } }>) => (
  <div className="grid gap-3 md:grid-cols-2">
    {[props.left, props.right].map((side, k) => (
      <Card key={k} title={side.title} className={k ? 'border-primary/40' : undefined}>
        <ul className="list-disc space-y-1.5 pl-5 text-sm">{side.points.map((p, i) => <li key={i}><Text text={p} /></li>)}</ul>
      </Card>
    ))}
  </div>
)

export const Timeline = ({ props }: P<{ items: { date: string; title: string; text: string }[] }>) => (
  <ol className="relative space-y-4 border-l-2 border-primary/30 pl-5">
    {props.items.map((it, i) => (
      <motion.li key={i} initial={{ opacity: 0, x: -8 }} animate={{ opacity: 1, x: 0 }} transition={{ delay: i * 0.08 }} className="relative">
        <span className="absolute top-1 -left-[1.6rem] size-3 rounded-full border-2 border-card bg-primary" />
        <p className="text-xs font-medium text-primary">{it.date}</p>
        <p className="font-medium">{it.title}</p>
        <p className="text-sm text-muted-foreground"><Text text={it.text} /></p>
      </motion.li>
    ))}
  </ol>
)

export const SourceList = () => {
  const { sources, onOpen } = useContext(ReportContext)
  return (
    <Card title="資料來源">
      <ol className="space-y-1 text-sm">
        {sources.map((s) => (
          <li key={s.n}>
            <CiteChip n={s.n} source={s} onOpen={onOpen} /> {s.sourceName} 第 {s.pageFrom} 頁{s.label ? `・${s.label}` : ''}
          </li>
        ))}
      </ol>
    </Card>
  )
}
