import { describe, expect, it } from 'vitest'
import type { RunView, Step } from '@/lib/query'
import { LANE_CAPTION, laneCards, laneDetails, laneNarration, laneSource, expandFocus, replayExpanding, retrieveFunnel, replayFrames, replayView, shouldCollapse } from './lanes'
import { stages } from './flow'

const step = (ordinal: number, action: string, detail: Record<string, unknown>, status = 'DONE'): Step => ({
  ordinal, action, label: action, status, detail, startedAt: '2026-11-09T00:00:00Z', finishedAt: status === 'DONE' ? '2026-11-09T00:00:01Z' : null,
})
const hit = (id: string, doc: string, score: number, pageFrom = 1) => ({
  chunkId: id, documentId: doc, sourceName: `${doc}.pdf`, kind: 'CHUNK', pageFrom, pageTo: pageFrom, heading: null, snippet: `片段${id}`, tracks: ['vector'], score,
})

const view: RunView = {
  run: { id: 'r', projectId: 'p', question: 'Q', answersJson: null, status: 'ANSWERED', questionType: 'FACT', strategy: 's', error: null, createdAt: '', finishedAt: '' },
  outcome: { kind: 'ANSWER', answer: 'A', support: 0.8, strategy: 's', citations: [], clarification: null, contextTokens: 0 },
  steps: [
    step(1, 'analyze', { type: 'FACT' }),
    step(2, 'choose-strategy', { strategy: '精準查數字' }),
    step(3, 'retrieve', {
      hits: [hit('a', 'd1', 0.9, 3), hit('b', 'd2', 0.7, 5), hit('c', 'd1', 0.3, 40)],
      items: [
        { kind: 'CHUNK', chunkKind: null, documentId: 'd1', sourceName: 'd1.pdf', pageFrom: 2, pageTo: 4, label: null, tokens: 10 },
        { kind: 'CHUNK', chunkKind: null, documentId: 'd2', sourceName: 'd2.pdf', pageFrom: 5, pageTo: 5, label: null, tokens: 10 },
      ],
    }),
    step(4, 'facts', { facts: 3 }),
    step(5, 'graph', { contexts: 2 }),
    step(6, 'generate', { citations: 4 }),
    step(7, 'report', { ok: true }),
  ],
}

/** 橫向關卡：每關呈現該步驟實際處理的資料；重播時把完成的查詢還原成逐步進行。 */
describe('laneCards', () => {
  it('每一關都有白話說明', () => {
    for (const k of ['analyze', 'strategy', 'retrieve', 'expand', 'enrich', 'generate', 'report'] as const) {
      expect(LANE_CAPTION[k].length).toBeGreaterThan(5)
    }
  })

  it('檢索關：命中區塊依分數排序，沒直接送進回答（改用摘要或超出預算）的標記起來', () => {
    const cards = laneCards('retrieve', view)
    expect(cards.map((c) => c.id)).toEqual(['a', 'b', 'c'])
    expect(cards.map((c) => c.dropped)).toEqual([false, false, true])
    expect(cards[0].score).toBe(0.9)
  })

  it('檢索漏斗：只取有篩選意義的 trace 步驟，依序列出進→出', () => {
    const traced = { ...view, steps: [step(3, 'retrieve', { hits: [], items: [], trace: [
      { step: 'keywords', in: 1793, out: 6, tokens: 0, millis: 1, note: '' },
      { step: 'vector', in: 300, out: 77, tokens: 0, millis: 1, note: '' },
      { step: 'merge', in: 175, out: 40, tokens: 0, millis: 1, note: '' },
      { step: 'rerank', in: 40, out: 15, tokens: 0, millis: 1, note: '' },
      { step: 'jev', in: 15, out: 8, tokens: 0, millis: 1, note: '' },
      { step: 'budget', in: 31958, out: 12000, tokens: 0, millis: 1, note: '' },
    ] })] }
    expect(retrieveFunnel(traced)).toEqual([
      { step: 'vector', label: '向量相似', in: 300, out: 77 },
      { step: 'merge', label: '合併去重', in: 175, out: 40 },
      { step: 'rerank', label: '重新排序', in: 40, out: 15 },
      { step: 'jev', label: '相關性判斷', in: 15, out: 8 },
    ])
  })

  it('擴展關：依文件分組，卡片 id 用文件 id（讓區塊飛進文件卡）', () => {
    const cards = laneCards('expand', view)
    expect(cards.map((c) => c.id)).toEqual(['doc:d1', 'doc:d2'])
    expect(cards[0].title).toBe('d1.pdf')
  })

  it('關聯、整理與報告關', () => {
    expect(laneCards('enrich', view).map((c) => c.title)).toEqual(['表格事實', '圖譜關聯'])
    expect(laneCards('generate', view)[0].title).toContain('4')
    expect(laneCards('report', view)).toHaveLength(1)
  })

  it('檢索超過上限時只取前 6 塊並加一張「還有 N 塊」', () => {
    const many = { ...view, steps: [step(3, 'retrieve', { hits: Array.from({ length: 9 }, (_, i) => hit(`h${i}`, 'd', 1 - i / 10)), items: [] })] }
    const cards = laneCards('retrieve', many)
    expect(cards).toHaveLength(7)
    expect(cards[6].title).toBe('還有 3 塊')
  })
})

/** 舞台的步驟旁白、補充明細與承接來源：只講查詢紀錄裡真的有的事。 */
describe('查詢關卡的旁白與明細', () => {
  const rich: RunView = {
    ...view,
    run: { ...view.run, question: '臺北市有多少家庭雇主？' },
    steps: [
      step(1, 'analyze', { type: 'FACT', question: '臺北市 家庭雇主 人數', missing: '期間' }),
      step(2, 'choose-strategy', { strategy: '精準查數字', reason: '問的是單一數值', filter: '地區=臺北市', expansion: 'SECTION' }),
      step(3, 'retrieve', {
        hits: [hit('a', 'd1', 0.9, 3), hit('c', 'd1', 0.3, 40)],
        items: [{ kind: 'CHUNK', chunkKind: null, documentId: 'd1', sourceName: 'd1.pdf', pageFrom: 2, pageTo: 4, label: null, tokens: 120 }],
        trace: [
          { step: 'vector', in: 300, out: 77, tokens: 0, millis: 1, note: '' },
          { step: 'jev', in: 15, out: 8, tokens: 0, millis: 1, note: '門檻 0.5' },
        ],
      }),
      step(4, 'facts', { note: '找到 3 筆數值' }),
      step(5, 'graph', { contexts: 2, note: '補 2 份代表文件', items: [{ kind: 'DOCUMENT_DIGEST', chunkKind: null, documentId: 'd9', sourceName: 'd9.pdf', pageFrom: 1, pageTo: 1, label: null, tokens: 50 }] }),
      step(6, 'batch', {}),
      step(7, 'generate', { citations: 4, contextTokens: 5200, support: 0.82 }),
      step(8, 'report', { ok: true, note: '採用「比較」版型' }),
    ],
  }

  it('資料還沒回來時每一關仍有預設旁白', () => {
    for (const k of ['analyze', 'strategy', 'retrieve', 'expand', 'enrich', 'generate', 'report'] as const) {
      expect(laneNarration(k, null).length).toBeGreaterThanOrEqual(2)
    }
  })

  it('旁白帶入實際資料：問題、類型、策略理由、檢索各層進出數、引用與依據', () => {
    expect(laneNarration('analyze', rich).join('｜')).toContain('臺北市有多少家庭雇主？')
    expect(laneNarration('analyze', rich).join('｜')).toContain('查數字')
    expect(laneNarration('analyze', rich).join('｜')).toContain('期間')
    expect(laneNarration('strategy', rich).join('｜')).toContain('問的是單一數值')
    expect(laneNarration('retrieve', rich)).toEqual(['向量相似：300 筆 → 留 77 筆', '相關性判斷：15 筆 → 留 8 筆（門檻 0.5）'])
    expect(laneNarration('expand', rich).join('｜')).toContain('1 份文件')
    expect(laneNarration('expand', rich).join('｜')).toContain('120 tokens')
    expect(laneNarration('enrich', rich)).toEqual(['查表格事實：找到 3 筆數值', '沿知識圖譜找關聯：補 2 份代表文件'])
    const g = laneNarration('generate', rich).join('｜')
    expect(g).toContain('1 批')
    expect(g).toContain('5,200 tokens')
    expect(g).toContain('4 處引用')
    expect(g).toContain('82%')
    expect(laneNarration('report', rich).join('｜')).toContain('採用「比較」版型')
  })

  it('補充明細：理解、策略、關聯、整理關列出紀錄裡的欄位；沒有的不列', () => {
    expect(laneDetails('analyze', rich).map((c) => c.title)).toEqual(['臺北市 家庭雇主 人數', '期間'])
    expect(laneDetails('strategy', rich).map((c) => c.sub)).toEqual(['理由', '篩選範圍', '擴展層級'])
    expect(laneDetails('enrich', rich)).toEqual([{ id: 'g0', title: 'd9.pdf', sub: '圖譜補充・p.1' }])
    expect(laneDetails('generate', rich).map((c) => c.title)).toEqual(['約 5,200 tokens', '82%'])
    expect(laneDetails('analyze', view)).toEqual([])
    expect(laneDetails('retrieve', rich)).toEqual([])
  })

  it('承接來源：前一個有成果的關卡（略過的跳過）；第一關承接問題', () => {
    const p = stages(view)
    expect(laneSource(p, 'analyze', view)).toBe('問題：Q')
    expect(laneSource(p, 'expand', view)).toBe('檢索區塊：3 個區塊')
    const skipped = p.map((s) => (s.key === 'enrich' ? { ...s, state: 'skipped' as const, detail: undefined } : s))
    expect(laneSource(skipped, 'generate', view)).toBe('擴展來源：2 份文件')
  })
})

describe('replayView', () => {
  it('重播到第 k 步：之前的完成、第 k 步執行中、之後尚未出現，結果先隱藏', () => {
    const v = replayView(view, 3)
    expect(v.run.status).toBe('RUNNING')
    expect(v.outcome).toBeNull()
    expect(v.steps.map((s) => s.status)).toEqual(['DONE', 'DONE', 'RUNNING'])
    expect(stages(v).find((s) => s.key === 'retrieve')?.state).toBe('running')
  })

  it('檢索完成後多停一格給「擴展來源」', () => {
    const v = replayView(view, 4)
    expect(v.steps.map((s) => s.status)).toEqual(['DONE', 'DONE', 'DONE'])
    expect(replayExpanding(view, 4)).toBe(true)
    expect(replayExpanding(view, 3)).toBe(false)
    const st = expandFocus(stages(v))
    expect(st.find((s) => s.key === 'expand')).toMatchObject({ state: 'running', durationMs: undefined })
    expect(st.find((s) => s.key === 'enrich')?.state).toBe('queued')
    expect(replayView(view, 5).steps.at(-1)?.action).toBe('facts')
    expect(replayFrames(view)).toBe(8)
  })

  it('超過最後一步就是原本的結果', () => {
    expect(replayView(view, 99)).toBe(view)
  })
})

/** 跑完後收成完成列：查詢結束、沒在重播、使用者沒點關卡時收起。 */
describe('shouldCollapse', () => {
  it('結束且沒重播、沒點關卡才收起', () => {
    expect(shouldCollapse({ finished: true, replaying: false, picked: null })).toBe(true)
    expect(shouldCollapse({ finished: false, replaying: false, picked: null })).toBe(false)
    expect(shouldCollapse({ finished: true, replaying: true, picked: null })).toBe(false)
    expect(shouldCollapse({ finished: true, replaying: false, picked: 'retrieve' })).toBe(false)
  })

  it('剛跑完的停留期間（至少 2 秒）不收起，讓最後一關的動畫看得到', () => {
    expect(shouldCollapse({ finished: true, replaying: false, picked: null, holding: true })).toBe(false)
  })
})
