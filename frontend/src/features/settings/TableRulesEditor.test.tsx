import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import type { Setting } from '@/lib/admin'
import { regexError, switchJudge, TableRulesEditor } from './TableRulesEditor'

/** 與內建規則（api 的 table-rules/gov-statistics.json）同結構的精簡版。 */
const rules = JSON.stringify({
  unitPatterns: ['單\s*位\s*[：:]\s*([^\s|]+)'],
  labelUnits: ['%', '千人'],
  missingMarkers: ['---'],
  totalMarkers: ['總計', '合計'],
  unitConversions: { 千人: ['人', 1000] },
  titlePatterns: ['^表\s*[0-9]+'],
  types: [
    { id: 'time-series', name: '歷年時間序列表', description: '列為各年度', rowPattern: '^\d{2,3}\s*年' },
    { id: 'cross-tab', name: '特性別交叉表', description: '列為特性分組', rowKeywords: ['男', '女'] },
  ],
  documentMetadata: { title: ['(.+報告)'] },
  futureField: { keep: true },
})

const setting = { key: 'table.rules.gov-statistics', value: rules, defaultValue: rules, type: 'JSON', source: 'DEFAULT' } as Setting

/** 表格規則表單：取代直接編 JSON；不認得的欄位保留；無效正規式不能存。 */
describe('TableRulesEditor', () => {
  it('列出表格類型與合計字樣；加一個合計字樣後儲存，其他內容不變', () => {
    const onSave = vi.fn()
    render(<TableRulesEditor setting={setting} onSave={onSave} />)
    expect(screen.getByLabelText('表格類型 特性別交叉表')).toBeTruthy()
    const input = screen.getByLabelText('新增合計字樣')
    fireEvent.change(input, { target: { value: '全體' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    fireEvent.click(screen.getByRole('button', { name: '儲存' }))
    const saved = JSON.parse(onSave.mock.calls[0][0])
    const orig = JSON.parse(rules)
    expect(saved.totalMarkers).toEqual([...orig.totalMarkers, '全體'])
    expect({ ...saved, totalMarkers: orig.totalMarkers }).toEqual(orig)
  })

  it('正規式寫錯時標示並不能儲存', () => {
    render(<TableRulesEditor setting={setting} onSave={vi.fn()} />)
    fireEvent.click(screen.getByRole('button', { name: /進階/ }))
    fireEvent.change(screen.getByLabelText('表名樣式 1'), { target: { value: '(未關' } })
    expect(screen.getByText(/1 條樣式寫法有誤/)).toBeTruthy()
    expect((screen.getByRole('button', { name: '儲存' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('切換判斷方式只留對應欄位', () => {
    expect(switchJudge({ id: 'a', name: 'A', description: '', rowPattern: 'x' }, 'rowKeywords')).toEqual({ id: 'a', name: 'A', description: '', rowKeywords: [] })
    expect(switchJudge({ id: 'a', name: 'A', description: '', rowPattern: 'x' }, 'headerPattern')).toEqual({ id: 'a', name: 'A', description: '', headerPattern: 'x' })
    expect(regexError('a(')).not.toBeNull()
  })
})
