import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import type { GraphNode } from '@/lib/insight'
import { FocusPanel } from './GraphPage'

const n = (id: string, kind: string, label: string): GraphNode => ({ id, kind, key: label, label, props: {} })

const focus = {
  topic: n('t', 'TOPIC', '就業與勞動'),
  docs: new Set(['d1', 'd2']),
  children: { REGION: [n('r', 'REGION', '臺中市')], INDICATOR: [n('i', 'INDICATOR', '很滿意')], PERIOD: [n('y', 'PERIOD', '2024 年')], CATEGORY: [] },
  ids: new Set(['t', 'd1', 'd2', 'r', 'i', 'y']),
}

/** 議題聚焦清單：列出子項、可只看一類、勾選查數值、點名稱看內容。 */
describe('FocusPanel', () => {
  it('列出子項與數量，只看地區時只剩地區', () => {
    render(<FocusPanel focus={focus} onSelect={() => {}} picked={() => false} onPick={() => {}} onClose={() => {}} />)
    expect(screen.getByText('議題・相關文件 2 份・子項 3 個')).toBeTruthy()
    expect(screen.getAllByRole('listitem')).toHaveLength(3)
    fireEvent.click(screen.getByRole('button', { name: '地區 1' }))
    expect(screen.getAllByRole('listitem')).toHaveLength(1)
    expect(screen.getByRole('button', { name: '地區：臺中市' })).toBeTruthy()
  })

  it('勾選與點名稱', () => {
    const onPick = vi.fn()
    const onSelect = vi.fn()
    render(<FocusPanel focus={focus} onSelect={onSelect} picked={() => false} onPick={onPick} onClose={() => {}} />)
    fireEvent.click(screen.getByLabelText('勾選 很滿意'))
    expect(onPick).toHaveBeenCalledWith(focus.children.INDICATOR[0])
    fireEvent.click(screen.getByRole('button', { name: '年度：2024 年' }))
    expect(onSelect).toHaveBeenCalledWith('y')
  })
})
