import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { DomainsPanel } from './DomainsPanel'

const list = [
  { id: 'gov-statistics', name: '政府統計報告', description: '統計', seedTopics: [{ name: '就業', description: null }], builtin: true, baseDomain: null },
  { id: 'custom-1', name: '醫院年報', description: null, seedTopics: [], builtin: false, baseDomain: 'gov-statistics' },
]

const show = () =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <DomainsPanel />
    </QueryClientProvider>,
  )

afterEach(() => vi.unstubAllGlobals())

/** 設定頁的領域：內建唯讀（只能複製），自訂可編輯、刪除；複製內建領域時表格範本預設沿用它。 */
describe('DomainsPanel', () => {
  it('內建領域沒有編輯／刪除；自訂領域顯示沿用的表格範本', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(list))))
    show()
    expect(await screen.findByText('醫院年報')).toBeTruthy()
    expect(screen.queryByLabelText('編輯 政府統計報告')).toBeNull()
    expect(screen.getByLabelText('編輯 醫院年報')).toBeTruthy()
    expect(screen.getByText(/表格範本：政府統計報告/)).toBeTruthy()
  })

  it('複製內建領域後送出：名稱加（複製）、議題帶入、範本沿用原領域', async () => {
    const fetchMock = vi.fn(async (_url: string, init?: RequestInit) =>
      new Response(init?.method === 'POST' ? JSON.stringify({ ...list[1], id: 'custom-2' }) : JSON.stringify(list)))
    vi.stubGlobal('fetch', fetchMock)
    show()
    fireEvent.click(await screen.findByLabelText('複製 政府統計報告'))
    expect((screen.getByLabelText('議題 1 名稱') as HTMLInputElement).value).toBe('就業')
    fireEvent.click(screen.getByRole('button', { name: '儲存' }))
    await waitFor(() => expect(fetchMock.mock.calls.some(([, i]) => i?.method === 'POST')).toBe(true))
    const [, init] = fetchMock.mock.calls.find(([, i]) => i?.method === 'POST')!
    expect(JSON.parse(String(init!.body))).toEqual({
      name: '政府統計報告（複製）', description: '統計', seedTopics: [{ name: '就業', description: null }], baseDomain: 'gov-statistics',
    })
  })
})
