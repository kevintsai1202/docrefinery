import { ChevronDown, Plus, Trash2, X } from 'lucide-react'
import { type ReactNode, useEffect, useState } from 'react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import type { Setting } from '@/lib/admin'
import { cn } from '@/lib/utils'
import { JsonEditor } from './SettingEditor'
import { ModeToggle } from './StrategyEditor'

/**
 * 表格規則（table.rules.<領域>）的表單編輯。JSON 結構見 api 的 table-rules/<領域>.json：
 * - 常用：表格類型（名稱、說明、判斷方式）、標籤單位字、合計字樣、缺值記號、單位換算；
 * - 進階（正規式，預設收合）：表名樣式、單位樣式、文件資訊擷取。
 * 不認得的欄位原樣保留。改完按「儲存」才送出；可切回 JSON。
 */

/** 一種表格類型：rowPattern／headerPattern 是正規式，rowKeywords 是列標籤關鍵字。 */
export interface TableType {
  id: string
  name: string
  description: string
  rowPattern?: string
  headerPattern?: string
  rowKeywords?: string[]
}

/** 規則（只列表單用到的欄位，其餘原樣保留）。 */
export interface TableRules {
  unitPatterns?: string[]
  labelUnits?: string[]
  missingMarkers?: string[]
  totalMarkers?: string[]
  /** 單位 → [基本單位, 倍數] */
  unitConversions?: Record<string, [string, number]>
  titlePatterns?: string[]
  types?: TableType[]
  documentMetadata?: Record<string, string[]>
  [k: string]: unknown
}

/** 判斷方式。 */
type Judge = 'rowPattern' | 'headerPattern' | 'rowKeywords'
const JUDGE: Record<Judge, string> = {
  rowKeywords: '列標籤含關鍵字',
  rowPattern: '列標籤符合樣式（正規式）',
  headerPattern: '欄標題符合樣式（正規式）',
}
const judgeOf = (t: TableType): Judge => (t.rowKeywords ? 'rowKeywords' : t.headerPattern != null ? 'headerPattern' : t.rowPattern != null ? 'rowPattern' : 'rowKeywords')

/** 文件資訊擷取的欄位名稱。 */
const META: Record<string, string> = { title: '報告名稱', publisher: '出版機關', publishDate: '出版日期', period: '資料時間' }

/** 正規式是否可用（前端用 JS 檢查；後端 Java 語法大致相同）。 */
export function regexError(s: string): string | null {
  try {
    new RegExp(s)
    return null
  } catch (e) {
    return (e as Error).message
  }
}

/** 把表格類型換成另一種判斷方式（清掉其他方式的欄位）。 */
export function switchJudge(t: TableType, j: Judge): TableType {
  const { rowPattern: _r, headerPattern: _h, rowKeywords: _k, ...rest } = t
  return j === 'rowKeywords' ? { ...rest, rowKeywords: t.rowKeywords ?? [] } : { ...rest, [j]: t.rowPattern ?? t.headerPattern ?? '' }
}

/** 標籤輸入：Enter 或逗號加入，× 移除。 */
function Chips({ values, onChange, placeholder, label }: { values: string[]; onChange: (v: string[]) => void; placeholder: string; label: string }) {
  const [text, setText] = useState('')
  const add = () => {
    const items = text.split(/[,，、]/).map((s) => s.trim()).filter((s) => s && !values.includes(s))
    if (items.length) onChange([...values, ...items])
    setText('')
  }
  return (
    <div className="flex flex-wrap items-center gap-1.5 rounded-md border p-1.5" aria-label={label}>
      {values.map((v) => (
        <span key={v} className="inline-flex items-center gap-1 rounded bg-muted px-2 py-0.5 text-xs">
          {v}
          <button type="button" aria-label={`移除 ${v}`} onClick={() => onChange(values.filter((x) => x !== v))} className="text-muted-foreground hover:text-foreground">
            <X className="size-3" />
          </button>
        </span>
      ))}
      <input
        value={text}
        onChange={(e) => setText(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            e.preventDefault()
            add()
          }
        }}
        onBlur={add}
        placeholder={placeholder}
        aria-label={`新增${label}`}
        className="min-w-24 flex-1 bg-transparent px-1 text-sm outline-none"
      />
    </div>
  )
}

/** 正規式清單：每列一個，無效的標紅。 */
function Patterns({ values, onChange, label }: { values: string[]; onChange: (v: string[]) => void; label: string }) {
  return (
    <div className="space-y-1.5" aria-label={label}>
      {values.map((v, i) => {
        const err = regexError(v)
        return (
          <div key={i} className="flex gap-2">
            <Input
              value={v}
              aria-label={`${label} ${i + 1}`}
              title={err ?? undefined}
              className={cn('font-mono text-xs', err && 'border-destructive')}
              onChange={(e) => onChange(values.map((x, j) => (j === i ? e.target.value : x)))}
            />
            <Button type="button" variant="ghost" size="icon" aria-label={`移除${label} ${i + 1}`} onClick={() => onChange(values.filter((_, j) => j !== i))}>
              <X />
            </Button>
          </div>
        )
      })}
      <Button type="button" variant="outline" size="sm" onClick={() => onChange([...values, ''])}>
        <Plus /> 加一條
      </Button>
    </div>
  )
}

/** 一個欄位區塊：標題＋說明＋內容。 */
function Field({ title, hint, children }: { title: string; hint: string; children: ReactNode }) {
  return (
    <div className="space-y-1.5">
      <p className="text-sm font-medium">{title}</p>
      <p className="text-xs text-muted-foreground">{hint}</p>
      {children}
    </div>
  )
}

export function TableRulesEditor({ setting, onSave, busy }: { setting: Setting; onSave: (v: string) => void; busy?: boolean }) {
  const [json, setJson] = useState(false)
  const [advanced, setAdvanced] = useState(false)
  const parse = (): TableRules | null => {
    try {
      return JSON.parse(setting.value) as TableRules
    } catch {
      return null
    }
  }
  const [draft, setDraft] = useState<TableRules | null>(parse)
  // 外部值變了（儲存、還原預設、切換範圍）就重載
  useEffect(() => setDraft(parse()), [setting.value]) // eslint-disable-line react-hooks/exhaustive-deps

  if (!draft) return <JsonEditor setting={setting} onSave={onSave} busy={busy} />
  const dirty = JSON.stringify(draft) !== JSON.stringify(parse())
  const set = (patch: Partial<TableRules>) => setDraft({ ...draft, ...patch })
  const types = draft.types ?? []
  const setType = (i: number, t: TableType) => set({ types: types.map((x, j) => (j === i ? t : x)) })
  const conv = Object.entries(draft.unitConversions ?? {})
  const setConv = (rows: [string, [string, number]][]) => set({ unitConversions: Object.fromEntries(rows) })
  const patterns = [
    ...(draft.titlePatterns ?? []), ...(draft.unitPatterns ?? []),
    ...types.flatMap((t) => [t.rowPattern, t.headerPattern].filter((x): x is string => x != null)),
    ...Object.values(draft.documentMetadata ?? {}).flat(),
  ]
  const invalid = patterns.filter((p) => regexError(p)).length
  const duplicateIds = new Set(types.map((t) => t.id)).size !== types.length

  return (
    <div className="w-full space-y-5">
      <div className="flex justify-end">
        <ModeToggle json={json} onChange={setJson} />
      </div>
      {json ? (
        <JsonEditor setting={setting} onSave={onSave} busy={busy} />
      ) : (
        <>
          <Field title="表格類型" hint="入庫時依判斷方式自動分類；判斷不了的交給 AI 依「說明」選擇。">
            <div className="grid gap-3 xl:grid-cols-2">
              {types.map((t, i) => {
                const j = judgeOf(t)
                return (
                  <section key={i} className="space-y-2 rounded-xl border p-3" aria-label={`表格類型 ${t.name || i + 1}`}>
                    <div className="flex gap-2">
                      <Input value={t.name} aria-label="類型名稱" placeholder="名稱" onChange={(e) => setType(i, { ...t, name: e.target.value })} />
                      <Input value={t.id} aria-label="類型代號" placeholder="代號（英數）" className="w-40 font-mono text-xs" onChange={(e) => setType(i, { ...t, id: e.target.value.replace(/[^a-z0-9-]/gi, '').toLowerCase() })} />
                      <Button type="button" variant="ghost" size="icon" aria-label={`刪除類型 ${t.name}`} onClick={() => set({ types: types.filter((_, k) => k !== i) })}>
                        <Trash2 />
                      </Button>
                    </div>
                    <Input value={t.description} aria-label="類型說明" placeholder="說明（AI 判斷時參考）" onChange={(e) => setType(i, { ...t, description: e.target.value })} />
                    <select className="h-9 w-full rounded-md border bg-transparent px-2 text-sm" aria-label="判斷方式" value={j} onChange={(e) => setType(i, switchJudge(t, e.target.value as Judge))}>
                      {(Object.keys(JUDGE) as Judge[]).map((k) => (
                        <option key={k} value={k}>{JUDGE[k]}</option>
                      ))}
                    </select>
                    {j === 'rowKeywords' ? (
                      <Chips label="列標籤關鍵字" values={t.rowKeywords ?? []} placeholder="輸入關鍵字後按 Enter（可用逗號一次加多個）" onChange={(v) => setType(i, { ...t, rowKeywords: v })} />
                    ) : (
                      <Patterns label={JUDGE[j]} values={[t[j] ?? '']} onChange={(v) => setType(i, { ...t, [j]: v[0] ?? '' })} />
                    )}
                  </section>
                )
              })}
            </div>
            <Button type="button" variant="outline" size="sm" onClick={() => set({ types: [...types, { id: `type-${types.length + 1}`, name: '', description: '', rowKeywords: [] }] })}>
              <Plus /> 新增表格類型
            </Button>
          </Field>

          <div className="grid gap-5 lg:grid-cols-2">
            <Field title="合計字樣" hint="列或欄標籤是這些字時當作合計（用來檢查加總）。">
              <Chips label="合計字樣" values={draft.totalMarkers ?? []} placeholder="例如：總計" onChange={(v) => set({ totalMarkers: v })} />
            </Field>
            <Field title="缺值記號" hint="儲存格是這些記號時當作沒有資料。">
              <Chips label="缺值記號" values={draft.missingMarkers ?? []} placeholder="例如：—" onChange={(v) => set({ missingMarkers: v })} />
            </Field>
            <Field title="標籤單位字" hint="標籤裡出現這些字時當作單位（例如「人數（千人）」）。">
              <Chips label="標籤單位字" values={draft.labelUnits ?? []} placeholder="例如：千人" onChange={(v) => set({ labelUnits: v })} />
            </Field>
            <Field title="單位換算" hint="查詢比較時把單位換成基本單位：1 千人＝1000 人。">
              <div className="space-y-1.5" aria-label="單位換算">
                {conv.map(([u, [base, factor]], i) => (
                  <div key={i} className="flex items-center gap-2 text-sm">
                    1
                    <Input value={u} aria-label={`換算 ${i + 1} 單位`} className="w-24" onChange={(e) => setConv(conv.map((r, k) => (k === i ? [e.target.value, r[1]] : r)))} />
                    ＝
                    <Input type="number" value={factor} aria-label={`換算 ${i + 1} 倍數`} className="w-32" onChange={(e) => setConv(conv.map((r, k) => (k === i ? [r[0], [r[1][0], Number(e.target.value)]] : r)))} />
                    <Input value={base} aria-label={`換算 ${i + 1} 基本單位`} className="w-20" onChange={(e) => setConv(conv.map((r, k) => (k === i ? [r[0], [e.target.value, r[1][1]]] : r)))} />
                    <Button type="button" variant="ghost" size="icon" aria-label={`移除換算 ${i + 1}`} onClick={() => setConv(conv.filter((_, k) => k !== i))}>
                      <X />
                    </Button>
                  </div>
                ))}
                <Button type="button" variant="outline" size="sm" onClick={() => setConv([...conv, ['', ['', 1]]])}>
                  <Plus /> 加換算
                </Button>
              </div>
            </Field>
          </div>

          <button type="button" onClick={() => setAdvanced(!advanced)} className="flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground" aria-expanded={advanced}>
            <ChevronDown className={cn('size-4 transition-transform', advanced && 'rotate-180')} /> 進階：樣式（正規式）
          </button>
          {advanced && (
            <div className="grid gap-5 lg:grid-cols-2">
              <Field title="表名樣式" hint="標題符合時才當作表名（例如「表 3-1」）。">
                <Patterns label="表名樣式" values={draft.titlePatterns ?? []} onChange={(v) => set({ titlePatterns: v })} />
              </Field>
              <Field title="單位樣式" hint="表格上方「單位：」說明，第一個括號抓單位。">
                <Patterns label="單位樣式" values={draft.unitPatterns ?? []} onChange={(v) => set({ unitPatterns: v })} />
              </Field>
              {Object.entries(draft.documentMetadata ?? {}).map(([k, v]) => (
                <Field key={k} title={`文件資訊：${META[k] ?? k}`} hint="從封面、版權頁擷取，第一個括號是要的值。">
                  <Patterns label={META[k] ?? k} values={v} onChange={(nv) => set({ documentMetadata: { ...draft.documentMetadata, [k]: nv } })} />
                </Field>
              ))}
            </div>
          )}

          <div className="flex items-center justify-end gap-3 border-t pt-3">
            {invalid > 0 && <span className="text-xs text-destructive">有 {invalid} 條樣式寫法有誤（紅框）</span>}
            {duplicateIds && <span className="text-xs text-destructive">表格類型代號重複</span>}
            {dirty && <Button variant="ghost" size="sm" onClick={() => setDraft(parse())}>放棄修改</Button>}
            <Button size="sm" disabled={!dirty || busy || invalid > 0 || duplicateIds} onClick={() => onSave(JSON.stringify(draft, null, 2))}>
              儲存
            </Button>
          </div>
        </>
      )}
    </div>
  )
}
