import { parseTableSummary, type TableSummaryView } from './tableSummary'
import { useQuery } from '@tanstack/react-query'
import { motion } from 'framer-motion'
import { Boxes, ExternalLink, FileText } from 'lucide-react'
import { Link } from 'react-router'
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from '@/components/ui/sheet'
import { ChunkById, ChunkContent } from '@/features/documents/ChunkBrowser'
import type { Chunk } from '@/lib/admin'
import { figures, type Source, viewerUrl } from '@/lib/query'
import { KIND_LABEL } from './flow'
import { KindIcon } from './StageDetail'

/** 依文件分組的來源；表格與圖片另外列出。 */
function group(sources: Source[]) {
  const docs = new Map<string, { id: string | null; name: string; sources: Source[] }>()
  for (const s of sources) {
    const k = s.documentId ?? s.sourceName ?? `#${s.n}`
    const d = docs.get(k) ?? { id: s.documentId, name: s.sourceName ?? '表格事實', sources: [] }
    d.sources.push(s)
    docs.set(k, d)
  }
  return {
    docs: [...docs.values()],
    tables: sources.filter((s) => s.chunkKind === 'TABLE' || s.kind === 'FACTS' || s.kind === 'TABLE_SUMMARY'),
    images: sources.filter((s) => s.chunkKind === 'IMAGE'),
  }
}

/**
 * 關聯資料面板：這次回答用到的文件、表格、圖片（圖片顯示縮圖）。點任一項開側邊明細。
 */
export function RelatedPanel({ sources, onOpen }: { sources: Source[]; onOpen: (n: number) => void }) {
  const { docs, tables, images } = group(sources)
  return (
    <aside className="space-y-5" aria-label="關聯資料">
      <Block title={`文件（${docs.length}）`}>
        {docs.map((d, i) => (
          <motion.li key={d.name + i} initial={{ opacity: 0, x: 12 }} animate={{ opacity: 1, x: 0 }} transition={{ delay: i * 0.05 }}>
            <button type="button" onClick={() => onOpen(d.sources[0].n)} className="flex w-full items-start gap-2 rounded-lg p-2 text-left hover:bg-muted">
              <FileText className="mt-0.5 size-4 shrink-0 text-primary" />
              <span className="min-w-0">
                <span className="block truncate text-sm font-medium">{d.name}</span>
                <span className="text-xs text-muted-foreground">
                  {d.sources.length} 段・頁 {[...new Set(d.sources.map((s) => s.pageFrom))].sort((a, b) => a - b).slice(0, 6).join('、')}
                </span>
              </span>
            </button>
          </motion.li>
        ))}
      </Block>
      {tables.length > 0 && (
        <Block title={`表格（${tables.length}）`}>
          {tables.map((s) => (
            <li key={s.n}>
              <button type="button" onClick={() => onOpen(s.n)} className="flex w-full items-center gap-2 rounded-lg p-2 text-left text-sm hover:bg-muted">
                <KindIcon kind="TABLE" />
                <span className="truncate">{s.label || `${s.sourceName} p.${s.pageFrom}`}</span>
              </button>
            </li>
          ))}
        </Block>
      )}
      {images.length > 0 && (
        <Block title={`圖片（${images.length}）`}>
          <li className="grid grid-cols-2 gap-2">
            {images.map((s) => (
              <Thumb key={s.n} source={s} onOpen={onOpen} />
            ))}
          </li>
        </Block>
      )}
    </aside>
  )
}

function Block({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section>
      <h3 className="mb-1 text-xs font-semibold tracking-wide text-muted-foreground uppercase">{title}</h3>
      <ul className="space-y-0.5">{children}</ul>
    </section>
  )
}

/** 圖片縮圖。 */
function Thumb({ source, onOpen }: { source: Source; onOpen: (n: number) => void }) {
  const { data } = useQuery({
    queryKey: ['figures', source.documentId, source.blockIds],
    queryFn: () => figures(source.documentId!, source.blockIds),
    enabled: Boolean(source.documentId && source.blockIds.length),
  })
  const img = data?.[0]
  return (
    <button type="button" onClick={() => onOpen(source.n)} className="aspect-[4/3] overflow-hidden rounded-lg border bg-muted" title={source.label ?? ''}>
      {img && <img src={img.imageUrl} alt={img.caption ?? ''} className="size-full object-cover" loading="lazy" />}
    </button>
  )
}

/**
 * 側邊明細：先顯示來源本身的內容——單一切塊顯示切塊（文字、重新排版的表格、原圖），
 * 表格事實、章節、文件摘要顯示送進回答的內容；再列文件、頁碼；最後才是「在向量空間查看」與「開啟原檔」。
 */
export function SourceDrawer({ source, projectId, onClose }: { source: Source | null; projectId?: string; onClose: () => void }) {
  const textChunk = source?.text ? fromText(source) : null
  // 表格重點是 JSON（各欄合計與分組最高最低）：轉成卡片，不要直接顯示 JSON
  const summary = source?.kind === 'TABLE_SUMMARY' && source.text ? parseTableSummary(source.text) : null
  const fallback = summary ? <TableSummaryCards view={summary} /> : textChunk && source?.documentId ? <ChunkContent chunk={textChunk} documentId={source.documentId} /> : textChunk ? <PlainContent chunk={textChunk} /> : (
    <p className="text-sm text-muted-foreground">這筆查詢紀錄沒有保存內容，請開啟原檔查看。</p>
  )
  return (
    <Sheet open={source != null} onOpenChange={(o) => !o && onClose()}>
      <SheetContent className="w-full overflow-y-auto sm:max-w-2xl">
        {source && (
          <>
            <SheetHeader>
              <SheetTitle className="flex items-center gap-2">
                <span className="rounded bg-primary/15 px-1.5 text-xs text-primary">〔{source.n}〕</span>
                <KindIcon kind={source.chunkKind ?? source.kind} />
                {source.label || (KIND_LABEL[source.kind] ?? source.kind)}
              </SheetTitle>
              <SheetDescription>
                {KIND_LABEL[source.kind] ?? source.kind}・{source.sourceName ?? '表格事實'}・第 {source.pageFrom}
                {source.pageTo > source.pageFrom ? `～${source.pageTo}` : ''} 頁・約 {source.tokens.toLocaleString()} tokens
              </SheetDescription>
            </SheetHeader>
            <div className="space-y-4 px-4 pb-6" aria-label="來源內容">
              {source.chunkId && source.documentId ? (
                <ChunkById documentId={source.documentId} chunkId={source.chunkId} fallback={fallback} />
              ) : (
                fallback
              )}
              <div className="flex flex-wrap gap-3 border-t pt-3 text-sm">
                {source.chunkId && projectId && (
                  <Link to={`/projects/${projectId}/vectors?chunk=${source.chunkId}&from=${source.chunkKind ?? source.kind}`} className="inline-flex items-center gap-1 text-primary hover:underline">
                    <Boxes className="size-4" /> 在向量空間查看
                  </Link>
                )}
                {source.documentId && (
                  <a href={viewerUrl(source.documentId, source.pageFrom)} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-primary hover:underline">
                    在原檔看完整頁面（第 {source.pageFrom} 頁） <ExternalLink className="size-3.5" />
                  </a>
                )}
              </div>
            </div>
          </>
        )}
      </SheetContent>
    </Sheet>
  )
}

/** 表格重點：每一欄一張卡，列出合計與各分組的最高、最低。 */
export function TableSummaryCards({ view }: { view: TableSummaryView }) {
  return (
    <div className="space-y-3" aria-label="表格重點">
      <p className="text-sm text-muted-foreground">{view.title}・{view.size}</p>
      {view.truncated && <p className="text-xs text-muted-foreground">內容較長，只列出前 {view.columns.length} 欄；完整數據請看原檔頁面。</p>}
      {view.columns.map((c, i) => (
        <section key={i} className="rounded-xl border p-3">
          <h4 className="mb-1 text-sm font-medium">{c.label}</h4>
          {c.total && <p className="mb-2 text-xs text-muted-foreground">合計：{c.total}</p>}
          {c.groups.length > 0 && (
            <table className="w-full text-xs">
              <thead className="text-muted-foreground">
                <tr><th className="py-1 text-left font-normal">分組</th><th className="text-left font-normal">最高</th><th className="text-left font-normal">最低</th><th className="text-right font-normal">項數</th></tr>
              </thead>
              <tbody>
                {c.groups.map((g, k) => (
                  <tr key={k} className="border-t">
                    <td className="py-1">{g.group}</td>
                    <td className="tabular-nums">{g.max}</td>
                    <td className="tabular-nums">{g.min}</td>
                    <td className="text-right tabular-nums">{g.count}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      ))}
    </div>
  )
}

/** 由來源內容做一個顯示用的切塊（有 Markdown 表格時當表格排版）。 */
function fromText(s: Source): Chunk {
  const text = s.text ?? ''
  const isTable = s.chunkKind === 'TABLE' || /^\s*\|.*\|\s*$/m.test(text)
  return {
    id: `source-${s.n}`,
    ordinal: s.n,
    kind: isTable ? 'TABLE' : (s.chunkKind ?? 'TEXT'),
    headingPath: [],
    pageFrom: s.pageFrom,
    pageTo: s.pageTo,
    blockIds: s.blockIds,
    content: text,
  }
}

/** 沒有文件 id（表格事實）時的內容：不讀圖片，表格照樣排版。 */
function PlainContent({ chunk }: { chunk: Chunk }) {
  return <ChunkContent chunk={{ ...chunk, kind: chunk.kind === 'IMAGE' ? 'TEXT' : chunk.kind }} documentId="" />
}
