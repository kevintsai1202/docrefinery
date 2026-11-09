import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Project } from '@/lib/api'
import { TopicsDialog } from './TopicsDialog'

const project: Project = {
  id: 'p1',
  name: '示範',
  domain: 'gov',
  createdAt: '2026-11-09T00:00:00Z',
  topics: [{ name: '交通', description: null, source: 'USER' }],
}

function mockFetch() {
  const calls: { url: string; method: string; body?: string }[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init?: RequestInit) => {
      calls.push({ url, method: init?.method ?? 'GET', body: init?.body as string | undefined })
      const json = (v: unknown) => new Response(JSON.stringify(v), { status: 200 })
      if (url.endsWith('/topic-suggestions')) return json({ topics: [{ name: '長照', description: '長期照顧' }] })
      return json({ ...project, topics: [] })
    }),
  )
  return calls
}

afterEach(() => vi.unstubAllGlobals())

/** 工作區的議題對話框：AI 建議可加入，按儲存才送出；沒變動時不能儲存。 */
describe('TopicsDialog', () => {
  it('AI 建議加入後儲存', async () => {
    const calls = mockFetch()
    render(
      <QueryClientProvider client={new QueryClient()}>
        <TopicsDialog project={project} />
      </QueryClientProvider>,
    )
    fireEvent.click(screen.getByRole('button', { name: /議題 1/ }))
    expect((screen.getByRole('button', { name: '儲存' }) as HTMLButtonElement).disabled).toBe(true)
    fireEvent.click(screen.getByRole('button', { name: /AI 建議/ }))
    fireEvent.click(await screen.findByRole('button', { name: '加入 長照' }))
    fireEvent.click(screen.getByRole('button', { name: '儲存' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true))
    const put = calls.find((c) => c.method === 'PUT')!
    expect(put.url).toBe('/api/v1/projects/p1/topics')
    expect(JSON.parse(put.body!).map((t: { name: string }) => t.name)).toEqual(['交通', '長照'])
  })
})
