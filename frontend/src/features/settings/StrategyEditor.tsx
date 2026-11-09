import { Braces, Copy, LayoutList, Plus, Trash2 } from 'lucide-react'
import { useEffect, useState } from 'react'
import { Input } from '@/components/ui/input'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Slider } from '@/components/ui/slider'
import type { Setting } from '@/lib/admin'
import { JsonEditor } from './SettingEditor'
import {
  copyStrategy,
  EXPANSIONS,
  FILTERS,
  NUMBER_FIELDS,
  parseByType,
  parseStrategies,
  QUESTION_TYPES,
  removeStrategy,
  serialize,
  setField,
  type Strategies,
  usedBy,
} from './strategies'

/** 下拉選單中代表「不寫這個欄位、用預設」的值。 */
const DEFAULT = '__default__'

/** 表單／JSON 切換鈕。 */
export function ModeToggle({ json, onChange }: { json: boolean; onChange: (json: boolean) => void }) {
  return (
    <button type="button" onClick={() => onChange(!json)} className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs text-muted-foreground hover:bg-muted">
      {json ? <LayoutList className="size-3.5" /> : <Braces className="size-3.5" />}
      {json ? '改用表單' : '直接編 JSON'}
    </button>
  )
}

/**
 * 檢索策略（retrieval.strategies）的表單編輯：每個策略一張卡片——名稱、篩選方式、擴展層級用下拉，
 * 門檻用滑桿（只在用到的篩選方式顯示），數量用數字欄位（留空＝用「RAG 檢索」的預設）；
 * 可複製、刪除（仍被問題類型使用的不能刪）、新增。每次修改立即儲存；可切換回 JSON。
 */
export function StrategiesEditor({ setting, byTypeJson, onSave, busy }: { setting: Setting; byTypeJson: string; onSave: (v: string) => void; busy?: boolean }) {
  const [json, setJson] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [newName, setNewName] = useState('')
  let all: Strategies
  try {
    all = parseStrategies(setting.value)
  } catch {
    return <JsonEditor setting={setting} onSave={onSave} busy={busy} />
  }
  const byType = parseByType(byTypeJson)
  /** 套用修改：成功就儲存，失敗顯示原因。 */
  const apply = (fn: () => Strategies) => {
    try {
      onSave(serialize(fn()))
      setError(null)
    } catch (e) {
      setError((e as Error).message)
    }
  }

  return (
    <div className="w-full space-y-3">
      <div className="flex justify-end">
        <ModeToggle json={json} onChange={setJson} />
      </div>
      {json ? (
        <JsonEditor setting={setting} onSave={onSave} busy={busy} />
      ) : (
        <>
          <div className="grid gap-3 xl:grid-cols-2">
            {Object.entries(all).map(([name, s]) => {
              const filter = typeof s.filter === 'string' ? s.filter : DEFAULT
              const used = usedBy(byType, name)
              return (
                <div key={name} className="space-y-3 rounded-xl border bg-background p-3" aria-label={`策略 ${name}`}>
                  <div className="flex items-center gap-2">
                    <Input
                      key={`${name}-${String(s.label ?? '')}`}
                      defaultValue={String(s.label ?? '')}
                      onBlur={(e) => e.target.value !== String(s.label ?? '') && apply(() => setField(all, name, 'label', e.target.value.trim()))}
                      onKeyDown={(e) => e.key === 'Enter' && (e.target as HTMLInputElement).blur()}
                      className="h-8 flex-1 font-medium"
                      aria-label={`${name} 的名稱`}
                      disabled={busy}
                    />
                    <code className="rounded bg-muted px-1.5 py-0.5 text-[11px] text-muted-foreground">{name}</code>
                    <button type="button" title="複製" onClick={() => apply(() => copyStrategy(all, name, uniqueName(all, name)))} className="rounded p-1 text-muted-foreground hover:bg-muted" disabled={busy}>
                      <Copy className="size-4" />
                    </button>
                    <button
                      type="button"
                      title={used.length ? `問題類型 ${used.join('、')} 正在使用，不能刪除` : '刪除'}
                      onClick={() => apply(() => removeStrategy(all, name, byType))}
                      className="rounded p-1 text-muted-foreground hover:bg-muted hover:text-destructive disabled:opacity-40"
                      disabled={busy || used.length > 0}
                      aria-label={`刪除 ${name}`}
                    >
                      <Trash2 className="size-4" />
                    </button>
                  </div>
                  {used.length > 0 && <p className="text-xs text-muted-foreground">使用中：{used.map((u) => QUESTION_TYPES.find((q) => q.value === u)?.label ?? u).join('、')}</p>}
                  <div className="grid gap-3 sm:grid-cols-2">
                    <Field label="篩選方式">
                      <EnumSelect value={filter} options={FILTERS} onChange={(v) => apply(() => setField(all, name, 'filter', v === DEFAULT ? undefined : v))} disabled={busy} label={`${name} 篩選方式`} />
                    </Field>
                    <Field label="給回答的範圍">
                      <EnumSelect value={typeof s.expansion === 'string' ? s.expansion : DEFAULT} options={EXPANSIONS} onChange={(v) => apply(() => setField(all, name, 'expansion', v === DEFAULT ? undefined : v))} disabled={busy} label={`${name} 擴展層級`} />
                    </Field>
                    {(filter === 'JEV' || filter === 'RERANK_JEV') && (
                      <Ratio label="Jev 門檻" value={s.jevThreshold} onCommit={(v) => apply(() => setField(all, name, 'jevThreshold', v))} disabled={busy} />
                    )}
                    {(filter === 'RERANK' || filter === 'RERANK_JEV') && (
                      <Ratio label="重排門檻" value={s.rerankThreshold} onCommit={(v) => apply(() => setField(all, name, 'rerankThreshold', v))} disabled={busy} />
                    )}
                    {NUMBER_FIELDS.map((f) => (
                      <Field key={f.key} label={f.label}>
                        <Input
                          key={`${name}-${f.key}-${String(s[f.key] ?? '')}`}
                          type="number"
                          min={f.min}
                          max={f.max}
                          defaultValue={s[f.key] == null ? '' : String(s[f.key])}
                          placeholder="預設"
                          onBlur={(e) => {
                            const raw = e.target.value.trim()
                            if (raw === String(s[f.key] ?? '')) return
                            const n = Math.round(Number(raw))
                            if (raw && (Number.isNaN(n) || n < f.min || n > f.max)) {
                              setError(`${f.label} 須在 ${f.min}～${f.max}`)
                              return
                            }
                            apply(() => setField(all, name, f.key, raw ? n : undefined))
                          }}
                          onKeyDown={(e) => e.key === 'Enter' && (e.target as HTMLInputElement).blur()}
                          className="h-8"
                          aria-label={`${name} ${f.label}`}
                          disabled={busy}
                        />
                      </Field>
                    ))}
                  </div>
                </div>
              )
            })}
          </div>
          <form
            className="flex items-center gap-2"
            onSubmit={(e) => {
              e.preventDefault()
              const n = newName.trim()
              if (!n) return
              apply(() => copyStrategy(all, '', n))
              setNewName('')
            }}
          >
            <Input value={newName} onChange={(e) => setNewName(e.target.value)} placeholder="新策略代碼（小寫英文，例如 broad）" className="h-8 w-72" aria-label="新策略代碼" />
            <button type="submit" disabled={busy || !newName.trim()} className="inline-flex items-center gap-1 rounded-md border px-2.5 py-1 text-xs hover:bg-muted disabled:opacity-50">
              <Plus className="size-3.5" /> 新增策略
            </button>
          </form>
        </>
      )}
      {error && <p className="text-xs text-destructive">{error}</p>}
    </div>
  )
}

/**
 * 問題類型對應策略（query.strategy-by-type）：四種問題類型各一個下拉，選項是目前的檢索策略。
 */
export function ByTypeEditor({ setting, strategiesJson, onSave, busy }: { setting: Setting; strategiesJson: string; onSave: (v: string) => void; busy?: boolean }) {
  const [json, setJson] = useState(false)
  let names: [string, string][] = []
  try {
    names = Object.entries(parseStrategies(strategiesJson)).map(([k, v]) => [k, String(v.label ?? k)])
  } catch {
    // 策略本身格式錯誤時只能用 JSON
  }
  const byType = parseByType(setting.value)
  return (
    <div className="w-full space-y-3">
      <div className="flex justify-end">
        <ModeToggle json={json} onChange={setJson} />
      </div>
      {json || names.length === 0 ? (
        <JsonEditor setting={setting} onSave={onSave} busy={busy} />
      ) : (
        <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
          {QUESTION_TYPES.map((q) => (
            <Field key={q.value} label={q.label} hint={q.hint}>
              <Select value={byType[q.value] ?? ''} onValueChange={(v) => onSave(serialize({ ...byType, [q.value]: v }))} disabled={busy}>
                <SelectTrigger className="h-8 w-full" aria-label={`${q.label} 使用的策略`}>
                  <SelectValue placeholder="選擇策略" />
                </SelectTrigger>
                <SelectContent>
                  {names.map(([k, label]) => (
                    <SelectItem key={k} value={k}>
                      {label}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
          ))}
        </div>
      )}
    </div>
  )
}

/** 欄位外框：標題（＋說明）＋控制項。 */
function Field({ label, hint, children }: { label: string; hint?: string; children: React.ReactNode }) {
  return (
    <label className="block space-y-1">
      <span className="text-xs font-medium text-muted-foreground">
        {label}
        {hint && <span className="ml-1 font-normal opacity-70">{hint}</span>}
      </span>
      {children}
    </label>
  )
}

/** 列舉下拉（含「用預設」）。 */
function EnumSelect({ value, options, onChange, disabled, label }: { value: string; options: readonly { value: string; label: string }[]; onChange: (v: string) => void; disabled?: boolean; label: string }) {
  return (
    <Select value={value} onValueChange={onChange} disabled={disabled}>
      <SelectTrigger className="h-8 w-full" aria-label={label}>
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        <SelectItem value={DEFAULT}>用預設</SelectItem>
        {options.map((o) => (
          <SelectItem key={o.value} value={o.value}>
            {o.label}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  )
}

/** 0～1 門檻滑桿；沒寫時顯示「預設」，放開時儲存。 */
function Ratio({ label, value, onCommit, disabled }: { label: string; value: unknown; onCommit: (v: number) => void; disabled?: boolean }) {
  const [v, setV] = useState(typeof value === 'number' ? value : 0.3)
  useEffect(() => setV(typeof value === 'number' ? value : 0.3), [value])
  return (
    <Field label={label}>
      <div className="flex h-8 items-center gap-3">
        <Slider value={[v]} min={0} max={1} step={0.05} disabled={disabled} onValueChange={([x]) => setV(x)} onValueCommit={([x]) => onCommit(Math.round(x * 100) / 100)} aria-label={label} />
        <span className="w-10 text-right text-sm tabular-nums">{typeof value === 'number' ? v.toFixed(2) : '預設'}</span>
      </div>
    </Field>
  )
}

/** 複製時的新名稱：name-2、name-3…。 */
function uniqueName(all: Strategies, name: string): string {
  for (let i = 2; ; i++) if (!(`${name}-${i}` in all)) return `${name}-${i}`
}
