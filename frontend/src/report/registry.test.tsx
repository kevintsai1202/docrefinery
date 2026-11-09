import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { TooltipProvider } from '@/components/ui/tooltip'
import { COMPONENT_TYPES } from './catalog'
import { normalizeRegion } from './extraComponents'
import { ReportView } from './ReportView'

// jsdom 沒有 canvas：圖表換成只顯示標題的假元件
vi.mock('./ChartView', () => ({ ChartView: ({ chart }: { chart: { title: string } }) => <div>圖表：{chart.title}</div> }))

/** 每種元件一個元素，全部掛在 Report 下（Columns、Slide 內再放子元素）。 */
const elements: Record<string, { type: string; props: Record<string, unknown>; children: string[] }> = {
  root: { type: 'Report', props: { title: '整合測試報告', summary: '摘要〔1〕', template: 'two-period', templateName: '兩期比較' }, children: ['sec', 'cols', 'slide', 'div', 'src'] },
  sec: { type: 'Section', props: { title: '段落' }, children: ['para', 'call', 'hl', 'quote', 'steps', 'foot', 'kf', 'delta', 'gauge', 'rank', 'prog', 'chart', 'heat', 'map', 'table', 'cmp', 'tl', 'fig'] },
  cols: { type: 'Columns', props: { count: 2 }, children: [] },
  slide: { type: 'Slide', props: { title: '投影片頁', layout: 'title-content', transition: 'fade' }, children: [] },
  div: { type: 'Divider', props: {}, children: [] },
  src: { type: 'SourceList', props: {}, children: [] },
  para: { type: 'Paragraph', props: { text: '段落文字〔1〕' }, children: [] },
  call: { type: 'Callout', props: { tone: 'info', text: '提示' }, children: [] },
  hl: { type: 'Highlights', props: { items: [{ title: '重點一', text: '說明〔1〕' }] }, children: [] },
  quote: { type: 'Quote', props: { text: '原文引述', source: 1 }, children: [] },
  steps: { type: 'Steps', props: { items: [{ title: '步驟一', text: '做法' }] }, children: [] },
  foot: { type: 'Footnote', props: { text: '註：四捨五入' }, children: [] },
  kf: { type: 'KeyFigures', props: { items: [{ label: '整體', value: 74.6, unit: '%', source: 1 }] }, children: [] },
  delta: { type: 'Delta', props: { label: '很滿意', before: { label: '112 年', value: 26.5 }, after: { label: '113 年', value: 29.1 }, unit: '%', source: 1 }, children: [] },
  gauge: { type: 'Gauge', props: { label: '比率環', value: 74.6, max: 100, unit: '%', source: 1 }, children: [] },
  rank: { type: 'Ranking', props: { title: '排行', unit: '%', items: [{ label: '甲', value: 1 }, { label: '乙', value: 2 }], source: [1] }, children: [] },
  prog: { type: 'Progress', props: { title: '比例條', unit: '%', max: 100, items: [{ label: '甲', value: 30 }], source: [1] }, children: [] },
  chart: { type: 'Chart', props: { title: '瀑布', kind: 'waterfall', unit: null, categories: ['a'], series: [{ name: 's', values: [1] }], source: [1] }, children: [] },
  heat: { type: 'Heatmap', props: { title: '熱度表', unit: '%', rows: ['很滿意'], columns: ['112 年'], values: [[26.5]], source: [1] }, children: [] },
  map: { type: 'RegionMap', props: { title: '縣市地圖', unit: '%', items: [{ region: '台中', value: 70.2 }], source: [1] }, children: [] },
  table: { type: 'DataTable', props: { title: '表格', columns: ['a'], rows: [['1']], source: [1] }, children: [] },
  cmp: { type: 'Comparison', props: { left: { title: '左邊', points: ['甲'] }, right: { title: '右邊', points: ['乙'] } }, children: [] },
  tl: { type: 'Timeline', props: { items: [{ date: '112 年', title: '事件一', text: '甲' }, { date: '113 年', title: '事件二', text: '乙' }] }, children: [] },
  fig: { type: 'Figure', props: { source: 1, caption: '圖說' }, children: [] },
}

const sources = [{ n: 1, kind: 'CHUNK', chunkKind: 'TEXT', documentId: null, sourceName: 'a.pdf', pageFrom: 3, pageTo: 3, label: null, chunkId: null, blockIds: [], tokens: 10 }]

describe('報告元件渲染', () => {
  it('24 種元件放在同一份報告都畫得出來', () => {
    expect(new Set(Object.values(elements).map((e) => e.type)).size).toBe(COMPONENT_TYPES.length)
    render(
      <QueryClientProvider client={new QueryClient()}>
        <TooltipProvider>
          <ReportView spec={{ root: 'root', elements } as never} env={{ sources, onOpen: () => {} }} fallback={<p>壞掉了</p>} />
        </TooltipProvider>
      </QueryClientProvider>,
    )
    expect(screen.queryByText('壞掉了')).toBeNull()
    expect(screen.getByText('版型：兩期比較')).toBeTruthy()
    for (const t of ['整合測試報告', '投影片頁', '重點一', '原文引述', '步驟一', '註：四捨五入', '比率環', '排行', '比例條', '圖表：瀑布', '熱度表', '縣市地圖', '左邊', '事件二', '資料來源']) {
      expect(screen.getAllByText(t).length, t).toBeGreaterThan(0)
    }
    // 增減由畫面計算：26.5 → 29.1 顯示 +2.6 個百分點
    expect(screen.getByText(/\+2\.6 個百分點/)).toBeTruthy()
  })

  it('縣市名稱正規化：台→臺、補縣市', () => {
    expect(normalizeRegion('台中')).toBe('臺中市')
    expect(normalizeRegion('臺北市')).toBe('臺北市')
    expect(normalizeRegion('嘉義')).toBe('嘉義縣')
  })
})
