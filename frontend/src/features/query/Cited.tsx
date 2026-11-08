import { Fragment, type ReactNode } from 'react'
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip'
import type { Source } from '@/lib/query'

/** 引用編號的小徽章：滑過顯示來源，點了開側邊明細。 */
export function CiteChip({ n, source, onOpen }: { n: number; source?: Source; onOpen?: (n: number) => void }) {
  const chip = (
    <button
      type="button"
      onClick={() => onOpen?.(n)}
      className="mx-0.5 inline-flex h-4 min-w-4 -translate-y-0.5 items-center justify-center rounded bg-primary/15 px-1 align-middle text-[10px] font-semibold text-primary hover:bg-primary/25"
      aria-label={`來源 ${n}`}
    >
      {n}
    </button>
  )
  if (!source) return chip
  return (
    <Tooltip>
      <TooltipTrigger asChild>{chip}</TooltipTrigger>
      <TooltipContent>
        {source.sourceName} 第 {source.pageFrom}
        {source.pageTo > source.pageFrom ? `～${source.pageTo}` : ''} 頁{source.label ? `｜${source.label}` : ''}
      </TooltipContent>
    </Tooltip>
  )
}

/** 把文字中的〔n〕換成引用徽章；換行保留。 */
export function Cited({ text, sources, onOpen }: { text: string; sources: Source[]; onOpen?: (n: number) => void }) {
  const byN = new Map(sources.map((s) => [s.n, s]))
  const out: ReactNode[] = []
  const re = /〔(\d+)〕/g
  let last = 0
  let m: RegExpExecArray | null
  while ((m = re.exec(text))) {
    out.push(text.slice(last, m.index))
    const n = Number(m[1])
    out.push(<CiteChip key={`${m.index}-${n}`} n={n} source={byN.get(n)} onOpen={onOpen} />)
    last = m.index + m[0].length
  }
  out.push(text.slice(last))
  return (
    <>
      {out.map((x, i) => (
        <Fragment key={i}>{x}</Fragment>
      ))}
    </>
  )
}

/** 純文字回答（沒有圖文報告時）：依空行分段。 */
export function AnswerText({ text, sources, onOpen }: { text: string; sources: Source[]; onOpen?: (n: number) => void }) {
  return (
    <div className="space-y-3 leading-relaxed">
      {text.split(/\n{2,}/).map((p, i) => (
        <p key={i} className="whitespace-pre-line">
          <Cited text={p} sources={sources} onOpen={onOpen} />
        </p>
      ))}
    </div>
  )
}
