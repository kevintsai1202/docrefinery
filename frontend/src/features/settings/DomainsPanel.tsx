import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Copy, Lock, Pencil, Plus, Trash2, X } from 'lucide-react'
import { useState } from 'react'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Skeleton } from '@/components/ui/skeleton'
import { Textarea } from '@/components/ui/textarea'
import { createDomain, type Domain, type DomainInput, deleteDomain, domains, updateDomain } from '@/lib/admin'

/** 編輯中的領域：id 為 null 是新增。 */
interface Draft extends DomainInput {
  id: string | null
}

const empty = (): Draft => ({ id: null, name: '', description: '', seedTopics: [], baseDomain: null })

/**
 * 設定頁的「領域」：列出內建（唯讀，可複製成新領域）與自訂領域（可編輯、刪除）。
 * 領域決定建立專案時的預設議題；自訂領域可選一個內建領域沿用它的表格種類與維度範本。
 */
export function DomainsPanel() {
  const qc = useQueryClient()
  const { data, isPending } = useQuery({ queryKey: ['domains'], queryFn: domains })
  const [draft, setDraft] = useState<Draft | null>(null)
  const [error, setError] = useState<string | null>(null)
  const builtins = (data ?? []).filter((d) => d.builtin)

  const save = useMutation({
    mutationFn: (d: Draft) => {
      const input: DomainInput = { name: d.name, description: d.description || null, seedTopics: d.seedTopics, baseDomain: d.baseDomain }
      return d.id ? updateDomain(d.id, input) : createDomain(input)
    },
    onSuccess: () => {
      setDraft(null)
      void qc.invalidateQueries({ queryKey: ['domains'] })
      // 新領域會多一組「表格規則」設定
      void qc.invalidateQueries({ queryKey: ['settings'] })
    },
    onError: (e: Error) => setError(e.message),
  })
  const remove = useMutation({
    mutationFn: deleteDomain,
    onSuccess: () => void qc.invalidateQueries({ queryKey: ['domains'] }),
    onError: (e: Error) => setError(e.message),
  })

  /** 打開編輯框（copy＝由內建領域複製成新領域，表格範本預設沿用它）。 */
  const open = (d: Domain | null, copy = false) => {
    setError(null)
    if (!d) return setDraft(empty())
    setDraft({
      id: copy ? null : d.id,
      name: copy ? `${d.name}（複製）` : d.name,
      description: d.description ?? '',
      seedTopics: (d.seedTopics ?? []).map((t) => ({ ...t })),
      baseDomain: copy ? (d.builtin ? d.id : (d.baseDomain ?? null)) : (d.baseDomain ?? null),
    })
  }

  return (
    <section className="space-y-3" aria-label="領域">
      <div className="flex items-center justify-between gap-3">
        <p className="text-sm text-muted-foreground">建立專案時選擇領域，決定預設議題與表格種類範本。內建領域不能修改，可以複製成新領域再改。</p>
        <Button size="sm" onClick={() => open(null)}>
          <Plus /> 新增領域
        </Button>
      </div>
      {error && !draft && <p className="rounded-lg bg-destructive/10 px-3 py-2 text-sm text-destructive">{error}</p>}
      {isPending && <Skeleton className="h-40 rounded-2xl" />}
      <div className="divide-y rounded-2xl border bg-card">
        {data?.map((d) => (
          <div key={d.id} className="flex flex-col gap-2 px-4 py-3 sm:flex-row sm:items-start">
            <div className="min-w-0 flex-1">
              <p className="flex items-center gap-2 text-sm font-medium">
                {d.name}
                {d.builtin ? (
                  <span className="flex items-center gap-1 rounded bg-muted px-1.5 py-0.5 text-[10px] text-muted-foreground"><Lock className="size-3" />內建</span>
                ) : (
                  <span className="rounded bg-primary/10 px-1.5 py-0.5 text-[10px] text-primary">自訂</span>
                )}
              </p>
              {d.description && <p className="mt-0.5 text-xs text-muted-foreground">{d.description}</p>}
              <p className="mt-1 text-xs text-muted-foreground">
                預設議題 {d.seedTopics?.length ?? 0} 個
                {!d.builtin && `・表格範本：${builtins.find((b) => b.id === d.baseDomain)?.name ?? '不帶範本'}`}
                {(d.seedTopics?.length ?? 0) > 0 && `：${d.seedTopics!.slice(0, 6).map((t) => t.name).join('、')}${d.seedTopics!.length > 6 ? '…' : ''}`}
              </p>
            </div>
            <div className="flex gap-1">
              <Button variant="ghost" size="sm" onClick={() => open(d, true)} aria-label={`複製 ${d.name}`}><Copy /> 複製</Button>
              {!d.builtin && (
                <>
                  <Button variant="ghost" size="sm" onClick={() => open(d)} aria-label={`編輯 ${d.name}`}><Pencil /> 編輯</Button>
                  <Button
                    variant="ghost"
                    size="sm"
                    aria-label={`刪除 ${d.name}`}
                    onClick={() => {
                      setError(null)
                      if (window.confirm(`刪除領域「${d.name}」？已有專案在用時不能刪。`)) remove.mutate(d.id)
                    }}
                  >
                    <Trash2 /> 刪除
                  </Button>
                </>
              )}
            </div>
          </div>
        ))}
      </div>

      <Dialog open={draft != null} onOpenChange={(o) => !o && setDraft(null)}>
        <DialogContent className="max-h-[90vh] overflow-y-auto sm:max-w-lg">
          <DialogHeader>
            <DialogTitle>{draft?.id ? '編輯領域' : '新增領域'}</DialogTitle>
            <DialogDescription>預設議題會在建立專案時帶入，之後在專案裡仍可調整。</DialogDescription>
          </DialogHeader>
          {draft && (
            <form
              id="domain-form"
              className="space-y-4"
              onSubmit={(e) => {
                e.preventDefault()
                setError(null)
                save.mutate(draft)
              }}
            >
              <label className="block space-y-1.5">
                <span className="text-sm font-medium">名稱</span>
                <Input value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} placeholder="例如：醫院年報" required />
              </label>
              <label className="block space-y-1.5">
                <span className="text-sm font-medium">說明</span>
                <Textarea value={draft.description ?? ''} onChange={(e) => setDraft({ ...draft, description: e.target.value })} placeholder="這類文件的內容與特性（AI 建議議題時參考）" rows={2} />
              </label>
              <label className="block space-y-1.5">
                <span className="text-sm font-medium">表格種類範本</span>
                <select
                  className="h-9 w-full rounded-md border bg-transparent px-3 text-sm"
                  value={draft.baseDomain ?? ''}
                  onChange={(e) => setDraft({ ...draft, baseDomain: e.target.value || null })}
                  aria-label="表格種類範本"
                >
                  <option value="">不帶範本（之後在專案自己定義）</option>
                  {builtins.map((b) => (
                    <option key={b.id} value={b.id}>沿用「{b.name}」</option>
                  ))}
                </select>
              </label>
              <fieldset className="space-y-2">
                <legend className="text-sm font-medium">預設議題</legend>
                {draft.seedTopics.map((t, i) => (
                  <div key={i} className="flex gap-2">
                    <Input
                      value={t.name}
                      aria-label={`議題 ${i + 1} 名稱`}
                      placeholder="議題名稱"
                      className="w-36 shrink-0"
                      onChange={(e) => setDraft({ ...draft, seedTopics: draft.seedTopics.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)) })}
                    />
                    <Input
                      value={t.description ?? ''}
                      aria-label={`議題 ${i + 1} 說明`}
                      placeholder="說明（選填）"
                      onChange={(e) => setDraft({ ...draft, seedTopics: draft.seedTopics.map((x, j) => (j === i ? { ...x, description: e.target.value } : x)) })}
                    />
                    <Button type="button" variant="ghost" size="icon" aria-label={`移除議題 ${i + 1}`} onClick={() => setDraft({ ...draft, seedTopics: draft.seedTopics.filter((_, j) => j !== i) })}>
                      <X />
                    </Button>
                  </div>
                ))}
                <Button type="button" variant="outline" size="sm" onClick={() => setDraft({ ...draft, seedTopics: [...draft.seedTopics, { name: '', description: null }] })}>
                  <Plus /> 加議題
                </Button>
              </fieldset>
              {error && <p className="rounded-lg bg-destructive/10 px-3 py-2 text-sm text-destructive">{error}</p>}
            </form>
          )}
          <DialogFooter>
            <Button variant="ghost" onClick={() => setDraft(null)}>取消</Button>
            <Button type="submit" form="domain-form" disabled={save.isPending || !draft?.name.trim()}>儲存</Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </section>
  )
}
