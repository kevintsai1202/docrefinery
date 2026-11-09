import type { Spec } from '@json-render/core'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { RenditionTabs } from './Renditions'

const auto = { root: 'a', elements: {} } as unknown as Spec
const other = { root: 'b', elements: {} } as unknown as Spec
const templates = [{ key: 'two-period', name: '兩期比較', description: null, builtin: true }, { key: 'ranking', name: '排行', description: null, builtin: true }]

/** 依網址回假資料；POST 記下送出的內容。 */
function server(renditions: unknown[]) {
  const posts: unknown[] = []
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url.includes('report-templates')) return new Response(JSON.stringify(templates))
    if (init?.method === 'POST') {
      posts.push(JSON.parse(String(init.body)))
      return new Response(JSON.stringify([...renditions, { id: 'r9', kind: 'REPORT', template: 'ranking', theme: null, status: 'QUEUED', spec: null, note: null, updatedAt: '' }]))
    }
    return new Response(JSON.stringify(renditions))
  }))
  return posts
}

const show = () =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RenditionTabs runId="run1" projectId="p1" auto={auto} autoName="兩期比較">
        {(spec) => <p>顯示：{spec?.root ?? '無'}</p>}
      </RenditionTabs>
    </QueryClientProvider>,
  )

afterEach(() => vi.unstubAllGlobals())

/** 結果的多份產出：自動＋加產的分頁、失敗可重新產生、加產時已有的範本不能再勾。 */
describe('RenditionTabs', () => {
  it('切換分頁顯示各份；失敗的顯示原因', async () => {
    server([
      { id: 'r1', kind: 'REPORT', template: 'ranking', theme: null, status: 'DONE', spec: other, note: '版型：排行', updatedAt: '' },
      { id: 'r2', kind: 'REPORT', template: 'free', theme: null, status: 'FAILED', spec: null, note: '必要元素不足', updatedAt: '' },
    ])
    show()
    expect(screen.getByText('顯示：a')).toBeTruthy()
    fireEvent.click(await screen.findByRole('tab', { name: /排行/ }))
    expect(screen.getByText('顯示：b')).toBeTruthy()
    fireEvent.click(screen.getByRole('tab', { name: /自由版型/ }))
    expect(screen.getByText(/必要元素不足/)).toBeTruthy()
    expect(screen.getByRole('button', { name: /重新產生/ })).toBeTruthy()
  })

  it('加產一份：已產生的不能勾，送出勾選的範本並切到新分頁', async () => {
    const posts = server([{ id: 'r1', kind: 'REPORT', template: 'two-period', theme: null, status: 'DONE', spec: other, note: null, updatedAt: '' }])
    show()
    await screen.findByRole('tab', { name: /兩期比較/ })
    fireEvent.click(screen.getByRole('button', { name: /加產一份/ }))
    const done = await screen.findByRole('checkbox', { name: /兩期比較/ })
    expect((done as HTMLInputElement).disabled).toBe(true)
    fireEvent.click(screen.getByRole('checkbox', { name: /排行/ }))
    fireEvent.click(screen.getByRole('button', { name: /產生 1 份/ }))
    await waitFor(() => expect(posts).toEqual([{ items: [{ kind: 'REPORT', template: 'ranking' }], regenerate: false }]))
    expect(await screen.findByText(/排隊中/)).toBeTruthy()
  })
})
