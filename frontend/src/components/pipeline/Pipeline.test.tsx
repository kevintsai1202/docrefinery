import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { Pipeline, type PipelineStep } from './Pipeline'

/** 流水線：依狀態顯示文字與成果、耗時格式、可點選時回呼 key 並標示目前步驟。 */
describe('Pipeline', () => {
  const steps: PipelineStep[] = [
    { key: 'parse', label: '解析', state: 'done', detail: '12 頁', durationMs: 2300 },
    { key: 'chunk', label: '切塊', state: 'running' },
    { key: 'digest', label: '摘要', state: 'queued' },
    { key: 'table', label: '表格', state: 'failed' },
  ]

  it('依狀態顯示成果或狀態文字', () => {
    render(<Pipeline steps={steps} />)
    expect(screen.getByText('12 頁')).toBeInTheDocument()
    expect(screen.getByText('2.3 s')).toBeInTheDocument()
    expect(screen.getByText('執行中')).toBeInTheDocument()
    expect(screen.getByText('排隊中')).toBeInTheDocument()
    expect(screen.getByText('失敗')).toBeInTheDocument()
    const items = screen.getAllByRole('listitem')
    expect(items.map((li) => li.dataset.state)).toEqual(['done', 'running', 'queued', 'failed'])
  })

  it('可點選時回呼步驟 key，目前步驟標 aria-current', () => {
    const onSelect = vi.fn()
    render(<Pipeline steps={steps} selected="chunk" onSelect={onSelect} />)
    fireEvent.click(screen.getByText('解析'))
    expect(onSelect).toHaveBeenCalledWith('parse')
    expect(screen.getByText('切塊').closest('button')).toHaveAttribute('aria-current', 'step')
  })

  it('不可點選時按鈕停用', () => {
    render(<Pipeline steps={steps} />)
    expect(screen.getByText('解析').closest('button')).toBeDisabled()
  })
})
