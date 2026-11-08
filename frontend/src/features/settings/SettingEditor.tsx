import { Check, Plus, X } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Input } from '@/components/ui/input'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Slider } from '@/components/ui/slider'
import { Switch } from '@/components/ui/switch'
import { Textarea } from '@/components/ui/textarea'
import type { Setting } from '@/lib/admin'
import { cn } from '@/lib/utils'

/** 列舉值的中文（看不懂的代碼才翻）。 */
const ENUM_LABEL: Record<string, string> = {
  OFF: '關閉',
  TEXT: '讀文字層',
  TEXT_SCAN_IMAGE: '讀文字層，掃描頁看圖',
  IMAGE: '一律看圖',
  JEV: 'Jev 判斷',
  RERANK_JEV: '重排＋Jev',
  RERANK: '只重排',
  NONE: '不篩選',
  AUTO: '自動',
  CHUNK: '區塊',
  SECTION: '章節',
  SUMMARY: '摘要',
  DOCUMENT: '全文',
  minimal: '最少',
  low: '低',
  medium: '中',
  high: '高',
}

/**
 * 一個設定值的呈現與編輯（立即儲存，不需要按儲存鈕）：
 * <ul>
 *   <li>開關、下拉、0～1 的比例（滑桿）：直接操作即儲存。</li>
 *   <li>數字、文字：雙擊進入編輯，Enter 或離開欄位儲存，Esc 取消。</li>
 *   <li>清單：標籤，× 移除、＋ 新增（Enter 確定）。</li>
 *   <li>JSON：雙擊展開文字框，格式正確才儲存。</li>
 * </ul>
 */
export function SettingEditor({ setting, onSave, busy }: { setting: Setting; onSave: (value: string) => void; busy?: boolean }) {
  const s = setting
  if (s.type === 'BOOLEAN') {
    return <Switch checked={s.value === 'true'} disabled={busy} onCheckedChange={(v) => onSave(String(v))} aria-label={s.label} />
  }
  if (s.type === 'ENUM') {
    return (
      <Select value={s.value} onValueChange={onSave} disabled={busy}>
        <SelectTrigger className="w-56" aria-label={s.label}>
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          {s.options.map((o) => (
            <SelectItem key={o} value={o}>
              {ENUM_LABEL[o] ?? o}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    )
  }
  if (s.type === 'DOUBLE' && s.min === 0 && s.max === 1) {
    return <RatioSlider setting={s} onSave={onSave} busy={busy} />
  }
  if (s.type === 'STRING_LIST') {
    return <ChipList setting={s} onSave={onSave} busy={busy} />
  }
  if (s.type === 'JSON') {
    return <JsonEditor setting={s} onSave={onSave} busy={busy} />
  }
  return <InlineText setting={s} onSave={onSave} busy={busy} />
}

/** 0～1 的比例：拖曳滑桿，放開時儲存。 */
function RatioSlider({ setting, onSave, busy }: { setting: Setting; onSave: (v: string) => void; busy?: boolean }) {
  const [v, setV] = useState(Number(setting.value))
  useEffect(() => setV(Number(setting.value)), [setting.value])
  return (
    <div className="flex w-64 items-center gap-3">
      <Slider value={[v]} min={0} max={1} step={0.05} disabled={busy} onValueChange={([x]) => setV(x)} onValueCommit={([x]) => onSave(String(Math.round(x * 100) / 100))} aria-label={setting.label} />
      <span className="w-10 text-right text-sm tabular-nums">{v.toFixed(2)}</span>
    </div>
  )
}

/** 雙擊編輯的數字或文字。 */
function InlineText({ setting, onSave, busy }: { setting: Setting; onSave: (v: string) => void; busy?: boolean }) {
  const [editing, setEditing] = useState(false)
  const [draft, setDraft] = useState(setting.value)
  const input = useRef<HTMLInputElement>(null)
  const numeric = setting.type === 'INT' || setting.type === 'DOUBLE'
  useEffect(() => setDraft(setting.value), [setting.value])
  useEffect(() => {
    if (editing) input.current?.select()
  }, [editing])

  const commit = () => {
    setEditing(false)
    if (draft.trim() !== setting.value) onSave(draft.trim())
  }
  if (!editing) {
    return (
      <button
        type="button"
        disabled={busy}
        onDoubleClick={() => setEditing(true)}
        onKeyDown={(e) => e.key === 'Enter' && setEditing(true)}
        title="雙擊編輯"
        className={cn('min-w-16 rounded-md border border-transparent px-2 py-1 text-left text-sm hover:border-border hover:bg-muted/50', numeric && 'text-right tabular-nums')}
      >
        {setting.value || <span className="text-muted-foreground">（空白）</span>}
        {numeric && setting.min != null && setting.max != null && (
          <span className="ml-2 text-xs text-muted-foreground">
            {setting.min}～{setting.max}
          </span>
        )}
      </button>
    )
  }
  return (
    <Input
      ref={input}
      autoFocus
      type={numeric ? 'number' : 'text'}
      min={setting.min ?? undefined}
      max={setting.max ?? undefined}
      step={setting.type === 'DOUBLE' ? 'any' : 1}
      value={draft}
      onChange={(e) => setDraft(e.target.value)}
      onBlur={commit}
      onKeyDown={(e) => {
        if (e.key === 'Enter') commit()
        if (e.key === 'Escape') {
          setDraft(setting.value)
          setEditing(false)
        }
      }}
      className={cn('h-8', numeric ? 'w-32 text-right' : 'w-80')}
      aria-label={setting.label}
    />
  )
}

/** 清單：標籤＋新增。 */
function ChipList({ setting, onSave, busy }: { setting: Setting; onSave: (v: string) => void; busy?: boolean }) {
  const items = setting.value.split(',').map((x) => x.trim()).filter(Boolean)
  const [adding, setAdding] = useState(false)
  const [draft, setDraft] = useState('')
  const save = (next: string[]) => onSave(next.join(','))
  return (
    <div className="flex max-w-md flex-wrap items-center gap-1.5">
      {items.map((it) => (
        <span key={it} className="inline-flex items-center gap-1 rounded-md bg-muted px-2 py-0.5 text-xs">
          {it}
          <button type="button" disabled={busy} onClick={() => save(items.filter((x) => x !== it))} aria-label={`移除 ${it}`} className="rounded hover:text-destructive">
            <X className="size-3" />
          </button>
        </span>
      ))}
      {adding ? (
        <Input
          autoFocus
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onBlur={() => setAdding(false)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && draft.trim()) {
              save([...items, draft.trim()])
              setDraft('')
              setAdding(false)
            }
            if (e.key === 'Escape') setAdding(false)
          }}
          className="h-6 w-28 text-xs"
          aria-label="新增項目"
        />
      ) : (
        <button type="button" disabled={busy} onClick={() => setAdding(true)} className="inline-flex items-center rounded-md border border-dashed px-1.5 py-0.5 text-xs text-muted-foreground hover:text-foreground" aria-label="新增">
          <Plus className="size-3" />
        </button>
      )}
    </div>
  )
}

/** JSON：雙擊展開編輯，格式錯誤時不儲存並提示。 */
export function JsonEditor({ setting, onSave, busy }: { setting: Setting; onSave: (v: string) => void; busy?: boolean }) {
  const [open, setOpen] = useState(false)
  const [draft, setDraft] = useState(setting.value)
  const [error, setError] = useState<string | null>(null)
  useEffect(() => setDraft(setting.value), [setting.value])
  if (!open) {
    return (
      <button type="button" onDoubleClick={() => setOpen(true)} title="雙擊編輯" className="max-w-md truncate rounded-md border border-transparent px-2 py-1 text-left font-mono text-xs text-muted-foreground hover:border-border">
        {setting.value.replace(/\s+/g, ' ').slice(0, 80)}…
      </button>
    )
  }
  const commit = () => {
    try {
      JSON.parse(draft)
      setError(null)
      setOpen(false)
      if (draft !== setting.value) onSave(draft)
    } catch (e) {
      setError((e as Error).message)
    }
  }
  return (
    <div className="w-full space-y-1.5">
      <Textarea autoFocus value={draft} onChange={(e) => setDraft(e.target.value)} className="min-h-48 font-mono text-xs" aria-label={setting.label} />
      {error && <p className="text-xs text-destructive">JSON 格式錯誤：{error}</p>}
      <div className="flex gap-2">
        <button type="button" disabled={busy} onClick={commit} className="inline-flex items-center gap-1 rounded-md bg-primary px-2 py-1 text-xs text-primary-foreground">
          <Check className="size-3" /> 套用
        </button>
        <button type="button" onClick={() => { setDraft(setting.value); setError(null); setOpen(false) }} className="rounded-md px-2 py-1 text-xs text-muted-foreground hover:bg-muted">
          取消
        </button>
      </div>
    </div>
  )
}
