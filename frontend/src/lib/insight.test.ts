import { describe, expect, it } from 'vitest'
import {
  auditSummary,
  causeLabel,
  edgePositions,
  factValue,
  visibleGraph,
  topicFocus,
  graphUrl,
  layoutGraph,
  nodeMeta,
  parseDetail,
  parseHighlights,
  selectionText,
  type GraphEdge,
  type GraphNode,
} from './insight'

const node = (id: string, kind = 'DOCUMENT', key = id): GraphNode => ({ id, kind, key, label: id, props: {} })

/** 圖譜與稽核的純函式：網址組成、版面、連線座標、文字整理。 */
describe('graph helpers', () => {
  it('graphUrl 帶種類、上限與搜尋加入的節點', () => {
    expect(graphUrl('p1', ['DOCUMENT', 'TOPIC'], ['n9'])).toBe('/api/v1/projects/p1/graph?kinds=DOCUMENT,TOPIC&limit=300&include=n9')
  })

  it('layoutGraph 每個節點都有有限座標，重算結果相同', () => {
    const nodes = [node('a'), node('b'), node('c')]
    const edges: GraphEdge[] = [{ src: 'a', dst: 'b', kind: 'HAS', weight: 1 }]
    const one = layoutGraph(nodes, edges)
    expect(one.size).toBe(3)
    for (const p of one.values()) expect(p.every(Number.isFinite)).toBe(true)
    expect(layoutGraph(nodes, edges).get('a')).toEqual(one.get('a'))
  })

  it('layoutGraph 沒有連線的節點不會離主體太遠', () => {
    const hub = node('hub')
    const leaves = Array.from({ length: 20 }, (_, i) => node(`l${i}`))
    const lonely = node('lonely')
    const edges: GraphEdge[] = leaves.map((l) => ({ src: 'hub', dst: l.id, kind: 'HAS', weight: 1 }))
    const pos = layoutGraph([hub, ...leaves, lonely], edges)
    const dist = (id: string) => Math.hypot(...pos.get(id)!)
    const farthestLeaf = Math.max(...leaves.map((l) => dist(l.id)))
    expect(dist('lonely')).toBeLessThan(farthestLeaf * 2.5)
  })

  it('edgePositions 只收兩端都在圖中的連線', () => {
    const pos = new Map<string, [number, number, number]>([
      ['a', [0, 0, 0]],
      ['b', [1, 2, 3]],
    ])
    const edges: GraphEdge[] = [
      { src: 'a', dst: 'b', kind: 'HAS', weight: 1 },
      { src: 'a', dst: 'zz', kind: 'HAS', weight: 1 },
    ]
    expect(Array.from(edgePositions(edges, pos))).toEqual([0, 0, 0, 1, 2, 3])
  })

  it('nodeMeta 略過 *Id 屬性', () => {
    expect(nodeMeta({ ...node('a', 'REGION'), props: { documentId: 'x', count: 3 } })).toBe('地區　count：3')
  })

  it('parseHighlights：JSON 壞掉或沒重點時回提示', () => {
    expect(parseHighlights('{"highlights":["甲","乙"]}')).toEqual(['甲', '乙'])
    expect(parseHighlights('{}')).toEqual(['（沒有表格重點）'])
    expect(parseHighlights('壞')).toEqual(['（沒有表格重點）'])
  })

  it('selectionText 依地區、指標、年度列出', () => {
    expect(selectionText({ regions: new Set(['臺中市']), indicators: new Set(), years: new Set(['2023']) })).toBe('地區：臺中市　年度：2023')
    expect(selectionText({ regions: new Set(), indicators: new Set(), years: new Set() })).toBe('（尚未選取）')
  })

  it('factValue 數值接單位', () => {
    expect(factValue({ value: '12', unit: '元' })).toBe('12 元')
    expect(factValue({ value: '12', unit: null })).toBe('12')
  })
})

describe('stable layout & client filter', () => {
  it('layoutGraph 已有座標的節點固定不動，新節點才排', () => {
    const nodes = [node('a'), node('b')]
    const edges: GraphEdge[] = [{ src: 'a', dst: 'b', kind: 'HAS', weight: 1 }]
    const pinned = new Map<string, [number, number, number]>([['a', [5, 6, 7]]])
    const pos = layoutGraph(nodes, edges, pinned)
    expect(pos.get('a')).toEqual([5, 6, 7])
    expect(pos.get('b')!.every(Number.isFinite)).toBe(true)
  })

  it('visibleGraph 依種類與隱藏議題過濾節點，連線只留兩端都看得到的', () => {
    const nodes = [node('d', 'DOCUMENT'), { ...node('t1', 'TOPIC', '交通'), label: '交通' }, { ...node('t2', 'TOPIC', '教育'), label: '教育' }, node('x', 'TABLE')]
    const edges: GraphEdge[] = [
      { src: 'd', dst: 't1', kind: 'ABOUT', weight: 1 },
      { src: 'd', dst: 't2', kind: 'ABOUT', weight: 1 },
      { src: 'd', dst: 'x', kind: 'HAS', weight: 1 },
    ]
    const v = visibleGraph(nodes, edges, new Set(['DOCUMENT', 'TOPIC']), new Set(['交通']))
    expect(v.nodes.map((n) => n.id)).toEqual(['d', 't2'])
    expect(v.edges.map((e) => e.dst)).toEqual(['t2'])
  })
})

describe('topic focus', () => {
  it('topicFocus：議題 → 相關文件 → 文件的地區、指標、年度、表格種類（去重、依種類分組）', () => {
    const t = { ...node('t', 'TOPIC', '就業'), label: '就業' }
    const t2 = { ...node('t2', 'TOPIC', '交通'), label: '交通' }
    const nodes = [t, t2, node('d1'), node('d2'), node('d3'), node('r', 'REGION'), node('i', 'INDICATOR'), node('y', 'PERIOD'), node('y2', 'PERIOD')]
    const e = (src: string, dst: string, kind = 'X'): GraphEdge => ({ src, dst, kind, weight: 1 })
    const edges = [e('d1', 't'), e('d2', 't'), e('d3', 't2'), e('d1', 'r'), e('d2', 'r'), e('d2', 'i'), e('d1', 'y'), e('d3', 'y2'), e('d1', 't2')]
    const f = topicFocus(nodes, edges, '就業')!
    expect(f.topic.id).toBe('t')
    expect([...f.docs].sort()).toEqual(['d1', 'd2'])
    expect(f.children.REGION.map((n) => n.id)).toEqual(['r'])
    expect(f.children.INDICATOR.map((n) => n.id)).toEqual(['i'])
    expect(f.children.PERIOD.map((n) => n.id)).toEqual(['y'])
    // 聚焦範圍：議題、文件、子項（不含其他議題與其他文件的子項）
    expect([...f.ids].sort()).toEqual(['d1', 'd2', 'i', 'r', 't', 'y'])
    expect(topicFocus(nodes, edges, '長照')).toBeNull()
  })
})

describe('audit helpers', () => {
  it('parseDetail 取出合計、細項；壞掉時回空', () => {
    const d = parseDetail('{"totalLabel":"總計","parts":[{"label":"男","value":1}],"total":3,"sum":1,"diff":2}')
    expect(d?.parts).toHaveLength(1)
    expect(parseDetail('x')).toBeNull()
  })

  it('causeLabel：未判斷、細項不全、其他附信心', () => {
    expect(causeLabel(null, null)).toBe('未判斷')
    expect(causeLabel('INCOMPLETE', 0.9)).toBe('細項不全：需跨頁合併或補擷取')
    expect(causeLabel('ROUNDING', 0.876)).toBe('四捨五入（88%）')
  })

  it('auditSummary：有無稽核紀錄與各狀態數', () => {
    expect(auditSummary({}, {})).toBe('尚未稽核；沒有發現')
    expect(auditSummary({ ran_at: '2026-11-09T00:00:00Z', tables: 5 }, { OPEN: 2, AUTO_CLEARED: 1 })).toMatch(/^上次稽核 .+，5 張表；待覆核 2、自動排除 1$/)
  })
})
