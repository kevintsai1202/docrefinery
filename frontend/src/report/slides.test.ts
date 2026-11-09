import { validateSpec, type Spec } from '@json-render/core'
import { describe, expect, it } from 'vitest'
import { pageAt, toSlides } from './slides'

const el = (type: string, props: Record<string, unknown>, children: string[] = []) => ({ type, props, children })

/** 自由版型常見：根下混著 Paragraph 與 Section。 */
const free = {
  root: 'r',
  elements: {
    r: el('Report', { title: '兩期比較', summary: '整體上升〔1〕' }, ['p1', 'c1', 's1', 'p2', 's2']),
    p1: el('Paragraph', { text: '前言' }),
    c1: el('Callout', { tone: 'info', text: '說明' }),
    s1: el('Section', { title: '主要變化' }, ['a', 'b', 'c']),
    a: el('Paragraph', { text: 'a' }),
    b: el('Paragraph', { text: 'b' }),
    c: el('Paragraph', { text: 'c' }),
    p2: el('Paragraph', { text: '結語' }),
    s2: el('Section', { title: '附註' }, []),
  },
} as unknown as Spec

/** 投影片切頁：標題頁、Section／Slide 各一頁、零散元素合一頁、逐步出現。 */
describe('toSlides', () => {
  it('標題頁＋零散元素合頁＋每個 Section 一頁', () => {
    const pages = toSlides(free)
    expect(pages.map((p) => [p.kind, p.title, p.steps])).toEqual([
      ['title', '兩期比較', 1],
      ['content', null, 2],
      ['content', '主要變化', 3],
      ['content', null, 1],
      ['content', '附註', 1],
    ])
    expect(pages[0].summary).toBe('整體上升〔1〕')
    // 每一頁的 spec 都是合法的 json-render spec
    for (const p of pages.slice(1)) expect(validateSpec(p.spec!).valid).toBe(true)
  })

  it('第一個子元素是標題版型的 Slide 時不另加標題頁；Slide 的換頁效果照 props', () => {
    const spec = {
      root: 'r',
      elements: {
        r: el('Report', { title: 'T', summary: null }, ['t', 'x']),
        t: el('Slide', { title: '封面', layout: 'title', transition: 'zoom' }),
        x: el('Slide', { title: '內容', layout: 'two-column', transition: 'slide' }, ['p']),
        p: el('Paragraph', { text: 'p' }),
      },
    } as unknown as Spec
    const pages = toSlides(spec)
    expect(pages.map((p) => [p.title, p.layout, p.transition])).toEqual([
      ['封面', 'title', 'zoom'],
      ['內容', 'two-column', 'slide'],
    ])
  })

  it('沒有內容時只有標題頁', () => {
    const spec = { root: 'r', elements: { r: el('Report', { title: 'T', summary: null }) } } as unknown as Spec
    expect(toSlides(spec).map((p) => p.kind)).toEqual(['title'])
  })

  it('pageAt 依步數只留前幾個子元素', () => {
    const page = toSlides(free)[2]
    const kids = (s: Spec) => (s.elements as Record<string, { children: string[] }>)[s.root].children
    expect(kids(pageAt(page, 1)!)).toEqual(['a'])
    expect(kids(pageAt(page, 2)!)).toEqual(['a', 'b'])
    expect(kids(pageAt(page, 3)!)).toEqual(['a', 'b', 'c'])
  })
})
