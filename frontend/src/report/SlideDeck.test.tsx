import type { Spec } from '@json-render/core'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { TooltipProvider } from '@/components/ui/tooltip'
import { SlideDeck } from './SlideDeck'

// jsdom 沒有 IntersectionObserver（長頁的 whileInView 需要）
vi.stubGlobal('IntersectionObserver', class { observe() {} unobserve() {} disconnect() {} takeRecords() { return [] } })
vi.mock('./ChartView', () => ({ ChartView: () => <div>圖表</div> }))

const el = (type: string, props: Record<string, unknown>, children: string[] = []) => ({ type, props, children })
const spec = {
  root: 'r',
  elements: {
    r: el('Report', { title: '報告標題', summary: '總結' }, ['s1', 's2']),
    s1: el('Section', { title: '第一段' }, ['a', 'b']),
    a: el('Paragraph', { text: '甲段文字' }),
    b: el('Paragraph', { text: '乙段文字' }),
    s2: el('Section', { title: '第二段' }, ['c']),
    c: el('Paragraph', { text: '丙段文字' }),
  },
} as unknown as Spec

const show = (mode: 'slides' | 'immersive', onClose = vi.fn()) =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <TooltipProvider>
        <SlideDeck spec={spec} env={{ sources: [], onOpen: () => {} }} mode={mode} onClose={onClose} />
      </TooltipProvider>
    </QueryClientProvider>,
  )

const key = (k: string) => fireEvent.keyDown(window, { key: k })

/** 投影片：鍵盤翻頁、頁內逐一出現、Esc 關閉；長頁：全部頁面一次排出。 */
describe('SlideDeck', () => {
  it('→ 翻頁，頁內元素逐一出現；← 往回', async () => {
    show('slides')
    expect(screen.getByRole('heading', { name: '報告標題' })).toBeTruthy()
    key('ArrowRight')
    expect(await screen.findByRole('heading', { name: '第一段' })).toBeTruthy()
    expect(screen.getByText('甲段文字')).toBeTruthy()
    expect(screen.queryByText('乙段文字')).toBeNull()
    key('ArrowRight')
    expect(await screen.findByText('乙段文字')).toBeTruthy()
    expect(screen.getByLabelText('頁碼').textContent).toBe('2 / 3')
    key('End')
    expect(await screen.findByRole('heading', { name: '第二段' })).toBeTruthy()
    key('Home')
    expect(await screen.findByRole('heading', { name: '報告標題' })).toBeTruthy()
  })

  it('Esc 關閉', () => {
    const onClose = vi.fn()
    show('slides', onClose)
    key('Escape')
    expect(onClose).toHaveBeenCalled()
  })

  it('長頁一次排出所有頁', () => {
    show('immersive')
    expect(screen.getByRole('heading', { name: '第一段' })).toBeTruthy()
    expect(screen.getByRole('heading', { name: '第二段' })).toBeTruthy()
    expect(screen.getByText('乙段文字')).toBeTruthy()
  })
})
