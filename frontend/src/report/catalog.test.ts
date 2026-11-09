import { describe, expect, it } from 'vitest'
import { catalog, COMPONENT_TYPES, LLM_TYPES, RULES } from './catalog'

/** 每個新元件一份合法範例（數字都是原始資料值；差額、比例由畫面計算）。 */
const SAMPLES: Record<string, unknown> = {
  Columns: { count: 2 },
  Slide: { title: '重點', layout: 'title-content', transition: 'fade' },
  Divider: {},
  Highlights: { items: [{ title: '整體持平', text: '滿意比率 74.6%〔1〕' }] },
  Quote: { text: '整體工作滿意比率為 74.6%', source: 1 },
  Steps: { items: [{ title: '抽樣', text: '分層隨機抽樣' }] },
  Footnote: { text: '註：百分比四捨五入' },
  Delta: { label: '很滿意', before: { label: '112 年', value: 26.5 }, after: { label: '113 年', value: 29.1 }, unit: '%', source: 1 },
  Gauge: { label: '整體滿意', value: 74.6, max: 100, unit: '%', source: 1 },
  Ranking: { title: '各縣市', unit: '%', items: [{ label: '臺北市', value: 80.1 }, { label: '臺中市', value: 70.2 }], source: [1] },
  Progress: { title: '組成', unit: '%', max: 100, items: [{ label: '很滿意', value: 29.1 }], source: [1] },
  Heatmap: { title: '滿意度', unit: '%', rows: ['很滿意'], columns: ['112 年', '113 年'], values: [[26.5, 29.1]], source: [1] },
  RegionMap: { title: '各縣市', unit: '%', items: [{ region: '臺中市', value: 70.2 }], source: [1] },
  Comparison: { left: { title: '112 年', points: ['持平'] }, right: { title: '113 年', points: ['很滿意上升'] } },
  Timeline: { items: [{ date: '112 年', title: '調查', text: '樣本 4,095 人' }, { date: '113 年', title: '調查', text: '樣本 4,085 人' }] },
  SourceList: {},
}

describe('報告元件目錄', () => {
  it('共 24 種元件，每種都有驗證規則', () => {
    expect(COMPONENT_TYPES).toHaveLength(24)
    expect(Object.keys(RULES).sort()).toEqual([...COMPONENT_TYPES].sort())
  })

  it('新元件的範例都通過結構驗證', () => {
    for (const [type, props] of Object.entries(SAMPLES)) {
      const def = catalog.data.components[type as keyof typeof catalog.data.components]
      expect(def, type).toBeTruthy()
      expect(def.props.safeParse(props).success, type).toBe(true)
    }
  })

  it('缺必要欄位驗證失敗', () => {
    expect(catalog.data.components.Delta.props.safeParse({ label: 'x', unit: null, source: 1 }).success).toBe(false)
    expect(catalog.data.components.Heatmap.props.safeParse({ title: 'x', unit: null, rows: [], columns: [], source: [1] }).success).toBe(false)
  })

  it('圖表新增面積、雙軸、瀑布三種', () => {
    const chart = catalog.data.components.Chart.props
    for (const kind of ['area', 'combo', 'waterfall']) {
      expect(chart.safeParse({ title: 't', kind, unit: null, categories: ['a'], series: [{ name: 's', values: [1] }], source: [1] }).success, kind).toBe(true)
    }
  })

  it('版面類元件只給樣板與編輯器用，LLM 自由排版看不到', () => {
    for (const t of ['Columns', 'Slide', 'Divider', 'Footnote', 'SourceList']) expect(LLM_TYPES, t).not.toContain(t)
    for (const t of ['Delta', 'Ranking', 'Heatmap', 'RegionMap', 'Highlights']) expect(LLM_TYPES, t).toContain(t)
  })

  it('數字欄位路徑：只驗原始值，不收差額或百分比', () => {
    expect(RULES.Delta.numbers).toEqual(['before.value', 'after.value'])
    expect(RULES.Heatmap.numbers).toEqual(['values[][]'])
    expect(RULES.Ranking.numbers).toEqual(['items[].value'])
  })
})
