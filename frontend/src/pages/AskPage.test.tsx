import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { exampleQuestions, ProjectPicker } from './AskPage'

const projects = [
  { id: 'p1', name: '勞動統計示範', domain: 'gov-statistics', createdAt: '2026-11-09T00:00:00Z', topics: [{ name: '就業與勞動', description: null, source: 'USER' }, { name: '人口與家庭', description: null, source: 'USER' }] },
  { id: 'p2', name: '空專案', domain: null, createdAt: '2026-11-08T00:00:00Z', topics: [] },
]

/** 顯示目前網址（驗證選專案後帶上 ?project=）。 */
function Where() {
  const loc = useLocation()
  return <output aria-label="網址">{loc.pathname + loc.search}</output>
}

afterEach(() => vi.unstubAllGlobals())

/** 詢問主功能：沒選專案時先選；議題變成範例問題。 */
describe('ProjectPicker', () => {
  it('列出專案卡片，選了就帶上 ?project=', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(projects), { status: 200 })))
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter initialEntries={['/ask']}>
          <Routes>
            <Route path="/ask" element={<><ProjectPicker /><Where /></>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )
    expect(screen.getByText('先選擇要詢問的專案')).toBeInTheDocument()
    fireEvent.click(await screen.findByRole('button', { name: /勞動統計示範/ }))
    expect(screen.getByLabelText('網址').textContent).toBe('/ask?project=p1')
  })
})

describe('exampleQuestions', () => {
  it('每個議題一句，最多 4 句；沒有議題時給通用問題', () => {
    expect(exampleQuestions(projects[0].topics)).toEqual(['就業與勞動有哪些重點數據？', '人口與家庭有哪些重點數據？'])
    expect(exampleQuestions([])).toEqual(['這些文件的重點是什麼？'])
    expect(exampleQuestions(Array.from({ length: 9 }, (_, i) => ({ name: `議題${i}`, description: null })))).toHaveLength(4)
  })
})
