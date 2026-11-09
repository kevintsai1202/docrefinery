import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AuditPanel } from './AuditPanel'

const finding = {
  id: 'f1',
  documentId: 'd1',
  tableId: 't1',
  sourceName: '家庭收支.pdf',
  title: '表 3 所得',
  pageNo: 12,
  kind: 'SUM',
  axis: 'ROW',
  row: 1,
  col: 2,
  detail: JSON.stringify({ totalLabel: '總計', parts: [{ label: '男', value: 1 }, { label: '女', value: 1 }], total: 3, sum: 2, diff: 1 }),
  cause: 'PARSE_ERROR',
  confidence: 0.7,
  status: 'OPEN',
  note: null,
}

/** 依網址回假資料，並記下所有請求。 */
function mockFetch(cross: unknown[] = []) {
  const calls: { url: string; method: string; body?: string }[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init?: RequestInit) => {
      calls.push({ url, method: init?.method ?? 'GET', body: init?.body as string | undefined })
      const json = (v: unknown) => new Response(JSON.stringify(v), { status: 200 })
      if (url.includes('/cross-table')) return json(cross)
      if (url.includes('/review')) return new Response('', { status: 200 })
      if (url.includes('/audit/run')) return json({ tables: 4, findings: 1, judged: 1 })
      return json({ run: { ran_at: '2026-11-09T00:00:00Z', tables: 4 }, counts: { OPEN: 1 }, findings: [finding] })
    }),
  )
  return calls
}

function renderPanel() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <AuditPanel projectId="p1" />
    </QueryClientProvider>,
  )
}

afterEach(() => vi.unstubAllGlobals())

/** 稽核面板：列出發現與摘要、切換狀態篩選、人工覆核、立即重跑、跨表差異空狀態。 */
describe('AuditPanel', () => {
  it('列出發現、原因與摘要；跨表差異沒有時顯示「沒有」', async () => {
    mockFetch()
    renderPanel()
    expect(await screen.findByText('表 3 所得')).toBeTruthy()
    expect(screen.getByText('解析錯誤（70%）')).toBeTruthy()
    expect(screen.getByText(/往下加，2 項/)).toBeTruthy()
    expect(screen.getByText(/待覆核 1$/)).toBeTruthy()
    expect(await screen.findByText('沒有')).toBeTruthy()
  })

  it('切換狀態篩選改變查詢參數', async () => {
    const calls = mockFetch()
    renderPanel()
    await screen.findByText('表 3 所得')
    fireEvent.click(screen.getByRole('button', { name: '全部' }))
    await waitFor(() => expect(calls.some((c) => c.url.endsWith('/audit?status='))).toBe(true))
  })

  it('覆核按鈕送出新狀態並重新載入；不顯示目前狀態的按鈕', async () => {
    const calls = mockFetch()
    renderPanel()
    await screen.findByText('表 3 所得')
    expect(screen.queryByRole('button', { name: '改回待覆核' })).toBeNull()
    const before = calls.filter((c) => c.url.includes('/audit?status=')).length
    fireEvent.click(screen.getByRole('button', { name: '確認錯誤' }))
    await waitFor(() => expect(calls.some((c) => c.url === '/api/v1/audit/f1/review' && c.body === '{"status":"CONFIRMED"}')).toBe(true))
    await waitFor(() => expect(calls.filter((c) => c.url.includes('/audit?status=')).length).toBeGreaterThan(before))
  })

  it('超過一頁時分頁：每頁 50 筆，可換頁', async () => {
    const many = Array.from({ length: 120 }, (_, i) => ({ ...finding, id: `f${i}`, title: `表 ${i}` }))
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string) =>
        new Response(JSON.stringify(url.includes('/cross-table') ? [] : { run: {}, counts: { OPEN: 120 }, findings: many }), { status: 200 }),
      ),
    )
    renderPanel()
    expect(await screen.findByText('表 0')).toBeTruthy()
    expect(screen.queryByText('表 50')).toBeNull()
    expect(screen.getByText('第 1／3 頁，共 120 筆')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: '下一頁' }))
    expect(await screen.findByText('表 50')).toBeTruthy()
    expect(screen.queryByText('表 0')).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '最後一頁' }))
    expect(await screen.findByText('表 119')).toBeTruthy()
  })

  it('立即重跑顯示結果筆數', async () => {
    mockFetch()
    renderPanel()
    await screen.findByText('表 3 所得')
    fireEvent.click(screen.getByRole('button', { name: /立即重跑/ }))
    expect(await screen.findByText('完成：4 張表、1 筆發現、新判斷 1 筆')).toBeTruthy()
  })

  it('LLM 看原表判定解析錯誤：顯示理由與建議值，按「採用修正」送出採用', async () => {
    const llm = {
      ...finding,
      llmVerdict: 'PARSE_ERROR',
      llmReason: '女應為 2',
      llmSuggest: JSON.stringify([{ label: '女', value: '2', row: 2, col: 2 }]),
    }
    const calls: { url: string; method: string }[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string, init?: RequestInit) => {
        calls.push({ url, method: init?.method ?? 'GET' })
        const json = (v: unknown) => new Response(JSON.stringify(v), { status: 200 })
        if (url.includes('/cross-table')) return json([])
        if (url.includes('/adopt')) return json({ updated: 1 })
        return json({ run: { ran_at: '2026-11-09T00:00:00Z', tables: 4 }, counts: { OPEN: 1 }, findings: [llm] })
      }),
    )
    renderPanel()
    expect(await screen.findByText(/LLM 看原表：解析錯誤/)).toBeTruthy()
    expect(screen.getByText('女應為 2')).toBeTruthy()
    expect(screen.getByText('女：1 → 2')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: '採用修正' }))
    await waitFor(() => expect(calls.some((c) => c.url === '/api/v1/audit/f1/adopt' && c.method === 'POST')).toBe(true))
  })

  it('LLM 判定原表如此：顯示說明、沒有採用按鈕', async () => {
    const asIs = { ...finding, status: 'AUTO_CLEARED', llmVerdict: 'SOURCE_AS_IS', llmReason: '圖上數字本身就加不起來', llmSuggest: null }
    vi.stubGlobal('fetch', vi.fn(async (url: string) => new Response(JSON.stringify(url.includes('/cross-table') ? [] : { run: {}, counts: {}, findings: [asIs] }), { status: 200 })))
    renderPanel()
    expect(await screen.findByText(/LLM 看原表：原表如此/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: '採用修正' })).toBeNull()
  })
})
