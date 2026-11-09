import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { CreateProjectDialog } from './ProjectsPage'

const domain = {
  id: 'gov',
  name: '政府統計報告',
  description: null,
  seedTopics: [
    { name: '就業與勞動', description: '勞動力' },
    { name: '交通', description: null },
  ],
}

/** 記下請求並回假資料。 */
function mockFetch() {
  const calls: { url: string; method: string; body?: string }[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init?: RequestInit) => {
      calls.push({ url, method: init?.method ?? 'GET', body: init?.body as string | undefined })
      const json = (v: unknown) => new Response(JSON.stringify(v), { status: 200 })
      if (url === '/api/v1/domains') return json([domain])
      if (url === '/api/v1/projects' && init?.method === 'POST') return json({ id: 'p9' })
      if (url.endsWith('/topics')) return json({ id: 'p9', topics: [] })
      return json([])
    }),
  )
  return calls
}

afterEach(() => vi.unstubAllGlobals())

/** 新增專案：選領域後帶入預設議題，可移除，建立後一併儲存議題。 */
describe('CreateProjectDialog', () => {
  it('建立時儲存領域預設議題（移除的不送）', async () => {
    const calls = mockFetch()
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter>
          <CreateProjectDialog open onOpenChange={() => {}} initialDomain="gov" />
        </MemoryRouter>
      </QueryClientProvider>,
    )
    fireEvent.change(screen.getByLabelText('專案名稱'), { target: { value: '示範' } })
    await screen.findByRole('button', { name: '移除 交通' })
    fireEvent.click(screen.getByRole('button', { name: '移除 交通' }))
    fireEvent.click(screen.getByRole('button', { name: /建立/ }))
    await waitFor(() => expect(calls.some((c) => c.url === '/api/v1/projects/p9/topics')).toBe(true))
    const put = calls.find((c) => c.url === '/api/v1/projects/p9/topics')!
    expect(put.method).toBe('PUT')
    expect(JSON.parse(put.body!)).toEqual([{ name: '就業與勞動', description: '勞動力', source: 'USER' }])
  })
})
