import { useQuery } from '@tanstack/react-query'
import { motion } from 'framer-motion'
import { Boxes, ExternalLink, Layers } from 'lucide-react'
import { useMemo, useState } from 'react'
import { Link } from 'react-router'
import { ExpandableCard } from '@/components/common/ExpandableCard'
import { Skeleton } from '@/components/ui/skeleton'
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from '@/components/ui/sheet'
import { KindIcon } from '@/features/query/StageDetail'
import { type Chunk, chunks, type DocTable, docTables, tableGrid } from '@/lib/admin'
import { tablesForChunk, tidyGrid } from './chunkTables'
import { figures, viewerUrl } from '@/lib/query'
import { cn } from '@/lib/utils'

/** 切塊種類的中文。 */
const KIND = { TEXT: '文字', TABLE: '表格', IMAGE: '圖片', LIST: '清單', HEADING: '標題' } as Record<string, string>

/** 切塊的第一行（去掉 Markdown 標記）。 */
function firstLine(c: Chunk): string {
  const line = c.content.split('\n').map((l) => l.replace(/^[#>|\-*\s]+/, '').replace(/\|/g, ' ').trim()).find(Boolean)
  return line ?? '（空白）'
}

/**
 * 切塊瀏覽：依第一層標題分組（預設收合，只顯示章節名稱與塊數），組內一塊一列（種類圖示＋第一行＋頁碼），
 * 上方可依種類篩選；點一塊從右側滑出完整內容（文字、重新排版的表格、原圖），並可跳到向量空間看它的鄰居。
 */
export function ChunkBrowser({ documentId, projectId }: { documentId: string; projectId: string }) {
  const { data, isPending } = useQuery({ queryKey: ['chunks', documentId], queryFn: () => chunks(documentId) })
  const [kind, setKind] = useState<string | null>(null)
  const [open, setOpen] = useState<Chunk | null>(null)

  const groups = useMemo(() => {
    const m = new Map<string, Chunk[]>()
    for (const c of data ?? []) {
      if (kind && c.kind !== kind) continue
      const k = c.headingPath[0] ?? '（未分章節）'
      m.set(k, [...(m.get(k) ?? []), c])
    }
    return [...m.entries()]
  }, [data, kind])
  const counts = useMemo(() => {
    const m = new Map<string, number>()
    for (const c of data ?? []) m.set(c.kind, (m.get(c.kind) ?? 0) + 1)
    return [...m.entries()]
  }, [data])

  if (isPending) return <Skeleton className="h-40 rounded-xl" />
  if (!data?.length) return <p className="text-sm text-muted-foreground">還沒有切塊。</p>

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center gap-1.5" role="toolbar" aria-label="依種類篩選">
        <button type="button" onClick={() => setKind(null)} className={cn('rounded-full border px-3 py-1 text-xs', !kind && 'border-primary bg-primary/10 text-primary')}>
          全部 {data.length}
        </button>
        {counts.map(([k, n]) => (
          <button
            key={k}
            type="button"
            onClick={() => setKind(kind === k ? null : k)}
            className={cn('inline-flex items-center gap-1 rounded-full border px-3 py-1 text-xs', kind === k && 'border-primary bg-primary/10 text-primary')}
          >
            <KindIcon kind={k} className="size-3" />
            {KIND[k] ?? k} {n}
          </button>
        ))}
      </div>
      <div className="space-y-2">
        {groups.map(([title, list], gi) => (
          <ExpandableCard
            key={title}
            title={title}
            icon={<Layers className="size-4 text-muted-foreground" />}
            summary={`${list.length} 塊・p.${list[0].pageFrom}${list.at(-1)!.pageTo > list[0].pageFrom ? `～${list.at(-1)!.pageTo}` : ''}`}
            defaultOpen={groups.length === 1 || gi === 0}
          >
            <ul className="divide-y">
              {list.map((c, i) => (
                <motion.li key={c.id} initial={{ opacity: 0, x: -6 }} animate={{ opacity: 1, x: 0 }} transition={{ delay: Math.min(i, 15) * 0.02 }}>
                  <button type="button" onClick={() => setOpen(c)} className="flex w-full items-center gap-2 py-2 text-left text-sm hover:bg-muted/50">
                    <span className="w-8 shrink-0 text-right text-xs text-muted-foreground tabular-nums">#{c.ordinal}</span>
                    <KindIcon kind={c.kind} />
                    <span className="min-w-0 flex-1 truncate">{firstLine(c)}</span>
                    {c.headingPath.length > 1 && <span className="hidden max-w-48 truncate text-xs text-muted-foreground md:inline">{c.headingPath.at(-1)}</span>}
                    <span className="shrink-0 text-xs text-muted-foreground">p.{c.pageFrom}</span>
                  </button>
                </motion.li>
              ))}
            </ul>
          </ExpandableCard>
        ))}
      </div>
      <ChunkDrawer chunk={open} documentId={documentId} projectId={projectId} onClose={() => setOpen(null)} />
    </div>
  )
}

/** Markdown 表格（| a | b |）轉成二維陣列；不是表格回 null。 */
function parseTable(text: string): string[][] | null {
  const lines = text.split('\n').filter((l) => l.trim().startsWith('|'))
  if (lines.length < 2) return null
  return lines
    .filter((l) => !/^\s*\|?\s*:?-{2,}/.test(l))
    .map((l) => l.trim().replace(/^\||\|$/g, '').split('|').map((c) => c.trim()))
}

/**
 * 切塊內容（直接顯示，不必開原檔）：
 * 所屬表格顯示完整格子（解析出的儲存格；附註切塊也會依標題找到同頁表格）、圖片顯示原圖、
 * Markdown 表格重新排版、文字保留換行。有完整格子時，表格切塊的「欄：…列：…」概述不重複顯示。
 */
export function ChunkContent({ chunk, documentId }: { chunk: Chunk; documentId: string }) {
  const table = chunk.kind === 'TABLE' ? parseTable(chunk.content) : null
  const imgs = useQuery({
    queryKey: ['figures', documentId, chunk.blockIds],
    queryFn: () => figures(documentId, chunk.blockIds.filter((b) => b.includes('picture'))),
    enabled: chunk.kind === 'IMAGE' && Boolean(documentId),
  })
  const tables = useQuery({ queryKey: ['doc-tables', documentId], queryFn: () => docTables(documentId), enabled: Boolean(documentId) })
  const matched = tables.data ? tablesForChunk(chunk, tables.data) : []
  let prose = table ? chunk.content.split('\n').filter((l) => !l.trim().startsWith('|')).join('\n').trim() : chunk.content
  if (matched.length && chunk.kind === 'TABLE') {
    prose = prose
      .split('\n')
      .filter((l) => !/^(欄|列)：/.test(l.trim()) && !/^#+\s/.test(l.trim()) && !/表格共 \d+ 列/.test(l))
      .join('\n')
      .trim()
  }
  return (
    <div className="space-y-3">
      {matched.map((t) => (
        <TableGrid key={t.id} table={t} />
      ))}
      {imgs.data?.map((f) => (
        <figure key={f.blockId} className="overflow-hidden rounded-lg border">
          <img src={f.imageUrl} alt={f.caption ?? ''} className="w-full" />
        </figure>
      ))}
      {table && !matched.length && <SimpleTable rows={table} />}
      {prose && <p className="text-sm leading-relaxed whitespace-pre-wrap">{prose}</p>}
    </div>
  )
}

/** 一個表格的完整格子（第一列當表頭；數字靠右）。 */
function TableGrid({ table }: { table: DocTable }) {
  const { data, isPending } = useQuery({ queryKey: ['table-grid', table.id], queryFn: () => tableGrid(table.id) })
  if (isPending) return <Skeleton className="h-32 rounded-lg" />
  const rows = data ? tidyGrid(data.grid) : []
  if (!rows.length) return null
  return (
    <div className="space-y-1" aria-label={`表格 ${table.title ?? ''}`}>
      <p className="flex items-baseline gap-2 text-sm font-medium">
        <KindIcon kind="TABLE" className="size-3.5" />
        {table.title ?? data?.caption ?? '表格'}
        {table.unit && <span className="text-xs font-normal text-muted-foreground">單位：{table.unit}</span>}
      </p>
      <SimpleTable rows={rows} />
    </div>
  )
}

/** 二維陣列畫成表格（第一列當表頭，可橫向捲動）。 */
function SimpleTable({ rows }: { rows: string[][] }) {
  return (
    <div className="max-h-[60vh] overflow-auto rounded-lg border">
      <table className="min-w-full text-xs">
        <tbody>
          {rows.map((r, i) => (
            <tr key={i} className={cn('border-t first:border-t-0', i === 0 && 'sticky top-0 bg-muted font-medium')}>
              {r.map((c, j) => (
                <td key={j} className={cn('min-w-16 max-w-56 px-2 py-1.5 align-top', /^[-\d.,%() ]+$/.test(c) && 'text-right whitespace-nowrap tabular-nums', j === 0 && 'min-w-24')}>
                  {c}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function ChunkDrawer({ chunk, documentId, projectId, onClose }: { chunk: Chunk | null; documentId: string; projectId: string; onClose: () => void }) {
  return (
    <Sheet open={chunk != null} onOpenChange={(o) => !o && onClose()}>
      <SheetContent className="w-full overflow-y-auto sm:max-w-2xl">
        {chunk && (
          <>
            <SheetHeader>
              <SheetTitle className="flex items-center gap-2">
                <KindIcon kind={chunk.kind} />
                切塊 #{chunk.ordinal}・{KIND[chunk.kind] ?? chunk.kind}
              </SheetTitle>
              <SheetDescription>
                {chunk.headingPath.join(' › ') || '（未分章節）'}・第 {chunk.pageFrom}
                {chunk.pageTo > chunk.pageFrom ? `～${chunk.pageTo}` : ''} 頁
              </SheetDescription>
            </SheetHeader>
            <div className="space-y-4 px-4 pb-6">
              <ChunkContent chunk={chunk} documentId={documentId} />
              <div className="flex flex-wrap gap-3 border-t pt-3 text-sm">
                <Link to={`/projects/${projectId}/vectors?chunk=${chunk.id}&from=${chunk.kind}`} className="inline-flex items-center gap-1 text-primary hover:underline">
                  <Boxes className="size-4" /> 在向量空間查看鄰近的切塊
                </Link>
                <a href={viewerUrl(documentId, chunk.pageFrom)} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-primary hover:underline">
                  在原檔看完整頁面 <ExternalLink className="size-3.5" />
                </a>
              </div>
            </div>
          </>
        )}
      </SheetContent>
    </Sheet>
  )
}

/**
 * 依 id 顯示一個切塊的內容（向量空間、查詢引用共用）：讀該文件的切塊清單（已快取時不重抓）再找出這塊。
 * 找不到時顯示 fallback（例如舊查詢沒有切塊 id）。
 */
export function ChunkById({ documentId, chunkId, fallback }: { documentId: string; chunkId: string; fallback?: React.ReactNode }) {
  const { data, isPending } = useQuery({ queryKey: ['chunks', documentId], queryFn: () => chunks(documentId) })
  if (isPending) return <Skeleton className="h-32 rounded-lg" />
  const chunk = data?.find((c) => c.id === chunkId)
  if (!chunk) return <>{fallback ?? <p className="text-sm text-muted-foreground">找不到這個切塊（文件可能已重新切塊）。</p>}</>
  return <ChunkContent chunk={chunk} documentId={documentId} />
}
