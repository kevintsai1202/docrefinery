import { Plus, Sparkles, Tag, X } from 'lucide-react'
import { useState } from 'react'
import { Input } from '@/components/ui/input'
import type { Topic } from '@/lib/api'

/** 保留給不屬於任何議題的內容（後端同樣禁止）。 */
const OTHER = '其他'

/**
 * 議題清單編輯（受控）：標籤可移除、輸入框 Enter 新增（去空白、不重複、不可用「其他」）、
 * 可附建議清單（領域預設或 AI 建議），點了加入，已加入的不再顯示。
 * 不負責儲存，由呼叫端決定何時送出（建立專案時、議題對話框按儲存時）。
 */
export function TopicsEditor({
  topics,
  onChange,
  suggestions = [],
}: {
  topics: Topic[]
  onChange: (next: Topic[]) => void
  suggestions?: Topic[]
}) {
  const [draft, setDraft] = useState('')
  /** 新增被拒時的提示。 */
  const [hint, setHint] = useState<string | null>(null)
  const names = new Set(topics.map((t) => t.name))
  const pending = suggestions.filter((s) => !names.has(s.name))

  const add = () => {
    const name = draft.trim()
    if (!name) return
    if (name === OTHER) return setHint('「其他」保留給不屬於任何議題的內容')
    if (names.has(name)) return setHint(`已經有「${name}」`)
    onChange([...topics, { name, description: null, source: 'USER' }])
    setDraft('')
    setHint(null)
  }

  return (
    <div className="space-y-3">
      <ul className="flex flex-wrap gap-1.5" aria-label="議題">
        {topics.length === 0 && <li className="text-sm text-muted-foreground">還沒有議題</li>}
        {topics.map((t) => (
          <li key={t.name} className="inline-flex items-center gap-1 rounded-md bg-primary/10 py-0.5 pr-1 pl-2 text-sm text-primary" title={t.description ?? undefined}>
            {t.source === 'AI' ? <Sparkles className="size-3" /> : <Tag className="size-3" />}
            {t.name}
            <button type="button" onClick={() => onChange(topics.filter((x) => x.name !== t.name))} aria-label={`移除 ${t.name}`} className="rounded p-0.5 hover:bg-primary/20">
              <X className="size-3" />
            </button>
          </li>
        ))}
      </ul>
      <div className="space-y-1">
        <div className="flex gap-2">
          <Input
            value={draft}
            onChange={(e) => {
              setDraft(e.target.value)
              setHint(null)
            }}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.nativeEvent.isComposing) {
                e.preventDefault()
                add()
              }
            }}
            placeholder="輸入議題名稱後按 Enter"
            aria-label="新增議題"
          />
          <button type="button" onClick={add} className="inline-flex shrink-0 items-center gap-1 rounded-lg border px-3 text-sm hover:bg-muted" aria-label="加入議題">
            <Plus className="size-4" />
          </button>
        </div>
        {hint && <p className="text-xs text-destructive">{hint}</p>}
      </div>
      {pending.length > 0 && (
        <div className="space-y-1.5">
          <p className="text-xs text-muted-foreground">建議（點一下加入）</p>
          <div className="flex flex-wrap gap-1.5">
            {pending.map((s) => (
              <button
                key={s.name}
                type="button"
                onClick={() => onChange([...topics, s])}
                aria-label={`加入 ${s.name}`}
                title={s.description ?? undefined}
                className="inline-flex items-center gap-1 rounded-md border border-dashed px-2 py-0.5 text-sm text-muted-foreground hover:border-primary hover:text-primary"
              >
                <Plus className="size-3" />
                {s.name}
              </button>
            ))}
          </div>
        </div>
      )}
    </div>
  )
}
