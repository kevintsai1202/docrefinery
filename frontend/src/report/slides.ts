import type { Spec } from '@json-render/core'

/**
 * 把一份報告 JSON（json-render flat spec）切成投影片頁（投影片與沉浸式長頁共用）。
 *
 * 規則（docs/plans/2026-11-10-詢問主功能與報告樣板.md 二之二）：
 * - 第一頁是標題頁（報告標題＋總結）；若第一個子元素已是 layout=title 的 Slide 就不另加。
 * - 根節點下的 Slide、Section 各成一頁；夾在中間的其他元素（自由版型常把 Paragraph、Callout 直接放在根下）
 *   依序合成一頁。
 * - 每頁的 spec 沿用完整 elements，只換 root（json-render 只畫 root 底下的元素）。
 * - 逐步出現：頁內第一層子元素一次出現一個（steps＝子元素數），不需要在 JSON 另外標 reveal。
 */

/** 換頁效果。 */
export type Transition = 'fade' | 'slide' | 'zoom'

/** 一頁投影片。 */
export interface SlidePage {
  key: string
  /** 標題頁（由簡報元件自己畫，不經 json-render） */
  kind: 'title' | 'content'
  title: string | null
  summary?: string | null
  layout: string
  transition: Transition
  /** 內容頁的 spec（root 是這一頁的 Section／Slide／合成頁） */
  spec: Spec | null
  /** 這一頁要按幾次才全部出現（標題頁 1） */
  steps: number
}

type El = { type: string; props: Record<string, unknown>; children?: string[] }

const TRANSITIONS: Transition[] = ['fade', 'slide', 'zoom']

/** 報告切頁。 */
export function toSlides(spec: Spec): SlidePage[] {
  const elements = spec.elements as Record<string, El>
  const root = elements[spec.root]
  if (!root) return []
  const children = (root.children ?? []).filter((k) => elements[k])
  const pages: SlidePage[] = []
  const first = elements[children[0]]
  if (!(first?.type === 'Slide' && first.props.layout === 'title')) {
    pages.push({
      key: '__title', kind: 'title', title: String(root.props.title ?? ''), summary: (root.props.summary as string | null) ?? null,
      layout: 'title', transition: 'fade', spec: null, steps: 1,
    })
  }
  /** 合成頁：根節點下零散的元素，用 Slide 包起來 */
  const extra: Record<string, El> = {}
  let loose: string[] = []
  const flush = () => {
    if (loose.length === 0) return
    const key = `__page_${pages.length}`
    extra[key] = { type: 'Slide', props: { title: null, layout: 'title-content', transition: 'fade' }, children: loose }
    pages.push(content(key, null, 'title-content', 'fade', loose.length))
    loose = []
  }
  for (const k of children) {
    const el = elements[k]
    if (el.type === 'Slide' || el.type === 'Section') {
      flush()
      const t = el.props.transition as Transition
      pages.push(content(k, (el.props.title as string | null) ?? null, String(el.props.layout ?? 'title-content'),
        TRANSITIONS.includes(t) ? t : 'fade', Math.max(1, (el.children ?? []).length)))
    } else {
      loose.push(k)
    }
  }
  flush()
  const all = { ...elements, ...extra }
  return pages.map((p) => (p.kind === 'content' ? { ...p, spec: { root: p.key, elements: all } as Spec } : p))
}

function content(key: string, title: string | null, layout: string, transition: Transition, steps: number): SlidePage {
  return { key, kind: 'content', title, layout, transition, spec: null, steps }
}

/** 第 step 步（1 起算）時這一頁的 spec：根元素只留前 step 個子元素。 */
export function pageAt(page: SlidePage, step: number): Spec | null {
  if (!page.spec) return null
  const elements = page.spec.elements as Record<string, El>
  const r = elements[page.spec.root]
  const kids = r.children ?? []
  if (step >= kids.length) return page.spec
  return { root: page.spec.root, elements: { ...elements, [page.spec.root]: { ...r, children: kids.slice(0, Math.max(1, step)) } } } as Spec
}
