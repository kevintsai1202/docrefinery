import { act, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { LiveList } from './LiveList'
import { Narration, narrationStates } from './Narration'

/** 步驟旁白：關卡執行中時一句句往下走，完成後全部打勾。 */
describe('narrationStates', () => {
  it('完成全勾、排隊全未開始；執行中依進度，走到底停在最後一句', () => {
    expect(narrationStates(3, 'done', 0)).toEqual(['done', 'done', 'done'])
    expect(narrationStates(3, 'queued', 2)).toEqual(['pending', 'pending', 'pending'])
    expect(narrationStates(3, 'running', 0)).toEqual(['active', 'pending', 'pending'])
    expect(narrationStates(3, 'running', 1)).toEqual(['done', 'active', 'pending'])
    expect(narrationStates(3, 'running', 9)).toEqual(['done', 'done', 'active'])
  })
})

describe('Narration', () => {
  afterEach(() => vi.useRealTimers())

  it('列出每一句與承接來源；執行中隨時間往下一句', () => {
    vi.useFakeTimers()
    render(<Narration steps={['切成區塊', '轉成向量']} state="running" source="解析：12/12 頁" stepMs={500} />)
    expect(screen.getByText('解析：12/12 頁')).toBeInTheDocument()
    const items = () => screen.getAllByRole('listitem').map((li) => li.dataset.state)
    expect(items()).toEqual(['active', 'pending'])
    act(() => { vi.advanceTimersByTime(600) })
    expect(items()).toEqual(['done', 'active'])
  })

  it('完成的關卡全部打勾', () => {
    render(<Narration steps={['切成區塊', '轉成向量']} state="done" />)
    expect(screen.getAllByRole('listitem').map((li) => li.dataset.state)).toEqual(['done', 'done'])
  })
})

/** 實際資料清單：列出這一關真的處理到的項目。 */
describe('LiveList', () => {
  it('列出標題與副標，總數比列出的多時顯示還有幾筆', () => {
    render(<LiveList label="最新切出的區塊" items={[{ id: 'a', title: '第三章', sub: 'p.12' }, { id: 'b', title: '第二章' }]} total={42} />)
    expect(screen.getByLabelText('最新切出的區塊')).toBeInTheDocument()
    expect(screen.getByText('第三章')).toBeInTheDocument()
    expect(screen.getByText('p.12')).toBeInTheDocument()
    expect(screen.getByText('共 42 筆，列出最新 2 筆')).toBeInTheDocument()
  })

  it('沒有項目時不顯示', () => {
    const { container } = render(<LiveList label="x" items={[]} />)
    expect(container).toBeEmptyDOMElement()
  })
})
