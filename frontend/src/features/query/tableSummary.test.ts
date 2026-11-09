import { describe, expect, it } from 'vitest'
import { parseTableSummary } from './tableSummary'

const json = JSON.stringify({
  cols: 8, rows: 25, unit: '%', title: '表3-1 勞工對整體工作之滿意情形',
  columns: [
    { col: 1, unit: '%', label: '總計', total: { row: 2, label: '110年', value: 100.0 }, groups: [] },
    { col: 2, unit: '%', label: '滿意計', groups: [
      { max: { row: 4, label: '112年', value: 74.6 }, min: { row: 2, label: '110年', value: 72.5 }, count: 4 },
      { max: { row: 7, label: '男', value: 75.7 }, min: { row: 8, label: '女', value: 73.6 }, count: 2, group: '性別' },
    ] },
  ],
})

/** 表格重點（TABLE_SUMMARY）：JSON 轉成可讀的欄位與分組最高最低；不是這個格式回 null。 */
describe('parseTableSummary', () => {
  it('解析欄位、合計與分組', () => {
    const t = parseTableSummary(json)!
    expect(t.title).toBe('表3-1 勞工對整體工作之滿意情形')
    expect(t.size).toBe('25 列 × 8 欄')
    expect(t.columns).toHaveLength(2)
    expect(t.columns[0].total).toBe('110年 100%')
    expect(t.columns[1].groups).toEqual([
      { group: '整體', max: '112年 74.6%', min: '110年 72.5%', count: 4 },
      { group: '性別', max: '男 75.7%', min: '女 73.6%', count: 2 },
    ])
  })

  it('內容被截斷（後端來源上限 6000 字，尾端加「…」）時，仍顯示完整的欄位', () => {
    const cut = json.slice(0, json.indexOf('"label":"女"')) + '…'
    const t = parseTableSummary(cut)!
    expect(t.title).toBe('表3-1 勞工對整體工作之滿意情形')
    expect(t.size).toBe('25 列 × 8 欄')
    expect(t.columns.map((c) => c.label)).toEqual(['總計'])
    expect(t.truncated).toBe(true)
  })

  it('不是表格重點格式回 null', () => {
    expect(parseTableSummary('一般文字')).toBeNull()
    expect(parseTableSummary('{"a":1}')).toBeNull()
  })
})
