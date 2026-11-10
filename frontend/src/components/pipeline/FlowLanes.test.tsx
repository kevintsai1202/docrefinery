import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { FlowLanes, type FlowLane } from './FlowLanes'

/** 橫向關卡：維持 e2e 依賴的結構（aria-label「處理流程」、li data-state、按鈕名稱含關卡名、aria-current）。 */
describe('FlowLanes', () => {
  const lanes: FlowLane[] = [
    { key: 'parse', label: '解析', state: 'done', detail: '12 頁', durationMs: 2300, caption: '辨識文字', content: <span>內容A</span> },
    { key: 'chunk', label: '切塊', state: 'running', caption: '切成區塊', content: <span>內容B</span> },
    { key: 'table', label: '表格', state: 'queued', caption: '拆成事實' },
  ]

  it('顯示狀態、成果、耗時；執行中的關卡展開說明與內容', () => {
    render(<FlowLanes lanes={lanes} />)
    expect(screen.getByLabelText('處理流程')).toBeInTheDocument()
    expect(screen.getAllByRole('listitem').map((li) => li.dataset.state)).toEqual(['done', 'running', 'queued'])
    expect(screen.getByText('12 頁')).toBeInTheDocument()
    expect(screen.getByText('2.3 s')).toBeInTheDocument()
    expect(screen.getByText('切成區塊')).toBeInTheDocument()
    expect(screen.getByText('內容B')).toBeInTheDocument()
  })

  it('點關卡回呼 key，選取的關卡標 aria-current 並展開', () => {
    const onSelect = vi.fn()
    render(<FlowLanes lanes={lanes} selected="parse" onSelect={onSelect} />)
    fireEvent.click(screen.getByRole('button', { name: /表格/ }))
    expect(onSelect).toHaveBeenCalledWith('table')
    expect(screen.getByRole('button', { name: /解析/ })).toHaveAttribute('aria-current', 'step')
    expect(screen.getByText('辨識文字')).toBeInTheDocument()
  })

  it('焦點關卡的舞台顯示步驟旁白與承接來源', () => {
    const withSteps: FlowLane[] = lanes.map((l) => (l.key === 'chunk' ? { ...l, narration: ['依章節切開', '轉成向量'], source: '解析：12 頁' } : l))
    render(<FlowLanes lanes={withSteps} />)
    expect(screen.getByLabelText('步驟說明')).toBeInTheDocument()
    expect(screen.getByText('依章節切開')).toBeInTheDocument()
    expect(screen.getByText('解析：12 頁')).toBeInTheDocument()
  })

  it('收起時顯示完成列與小標籤（結構不變），點標籤展開並選關卡', () => {
    const onSelect = vi.fn()
    const onExpand = vi.fn()
    const done: FlowLane[] = lanes.map((l) => ({ ...l, state: 'done', scene: <span>場景</span> }))
    render(<FlowLanes lanes={done} collapsed doneLabel="已完成，結果在下方" onSelect={onSelect} onExpand={onExpand} />)
    expect(screen.getByText('已完成，結果在下方')).toBeInTheDocument()
    expect(screen.queryByLabelText('處理動畫')).not.toBeInTheDocument()
    expect(screen.queryByText('場景')).not.toBeInTheDocument()
    expect(screen.getAllByRole('listitem').map((li) => li.dataset.state)).toEqual(['done', 'done', 'done'])
    fireEvent.click(screen.getByRole('button', { name: /表格/ }))
    expect(onSelect).toHaveBeenCalledWith('table')
    fireEvent.click(screen.getByRole('button', { name: '展開' }))
    expect(onExpand).toHaveBeenCalled()
  })
})
