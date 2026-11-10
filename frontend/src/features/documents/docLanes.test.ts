import { describe, expect, it } from 'vitest'
import type { TimelineStage } from '@/lib/admin'
import { DOC_CAPTION, docCollapsed, docItems, docNarration, docSource, docTokens, docTotal, replayTimeline } from './docLanes'

const st = (stage: string, status: string, counts: Record<string, unknown> = {}): TimelineStage => ({
  stage, label: stage, status, rawStatus: status, counts, startedAt: null, error: null,
})

/** 文件處理的橫向關卡：說明文字、依數量產生的小方塊、重播。 */
describe('docLanes', () => {
  it('主要階段都有白話說明', () => {
    for (const k of ['upload', 'parse', 'index', 'digest', 'classify', 'summary', 'table', 'align']) expect(DOC_CAPTION[k]).toBeTruthy()
  })

  it('小方塊數量依實際數量、上限 24；解析中依已解析頁數填滿', () => {
    expect(docTokens(st('index', 'DONE', { chunks: 42 }))).toEqual({ total: 24, filled: 24, more: 18 })
    expect(docTokens(st('parse', 'RUNNING', { pagesDone: 3, totalPages: 10 }))).toEqual({ total: 10, filled: 3, more: 0 })
    expect(docTokens(st('table', 'QUEUED'))).toEqual({ total: 0, filled: 0, more: 0 })
  })

  it('重播到第 k 階段：之前完成、第 k 執行中、之後排隊', () => {
    const s = [st('upload', 'DONE'), st('parse', 'DONE'), st('index', 'SKIPPED'), st('table', 'DONE')]
    expect(replayTimeline(s, 2).map((x) => x.status)).toEqual(['DONE', 'RUNNING', 'QUEUED', 'QUEUED'])
    expect(replayTimeline(s, 3).map((x) => x.status)).toEqual(['DONE', 'DONE', 'SKIPPED', 'QUEUED'])
    expect(replayTimeline(s, 9)).toBe(s)
  })
})

/** 舞台的步驟旁白、承接來源與實際資料清單。 */
describe('文件關卡的旁白與實際資料', () => {
  it('每一關都有至少三句步驟旁白，並帶入實際數量', () => {
    for (const k of ['upload', 'parse', 'index', 'digest', 'classify', 'summary', 'table', 'align']) {
      expect(docNarration(st(k, 'RUNNING')).length).toBeGreaterThanOrEqual(3)
    }
    expect(docNarration(st('index', 'DONE', { chunks: 42 })).join('｜')).toContain('42 個區塊')
    expect(docNarration(st('parse', 'RUNNING', { pagesDone: 3, totalPages: 10 })).join('｜')).toContain('3/10 頁')
    expect(docNarration(st('upload', 'DONE', { file: '年報.pdf' }))[0]).toContain('年報.pdf')
  })

  it('沒發生的事不講：沒有重寫、沒有待審、沒有無效數值時不出現對應句子', () => {
    const clean = docNarration(st('digest', 'DONE', { sections: 5, rewritten: 0, review: 0 })).join('｜')
    expect(clean).not.toContain('重寫')
    expect(clean).not.toContain('待審')
    const dirty = docNarration(st('digest', 'DONE', { sections: 5, rewritten: 2, review: 1 })).join('｜')
    expect(dirty).toContain('2 段')
    expect(dirty).toContain('1 段')
    expect(docNarration(st('table', 'DONE', { tables: 2, facts: 30, invalid: 0 })).join('｜')).not.toContain('無效')
  })

  it('承接來源依實際資料流向：表格入庫承接解析（不是前一格的摘要）', () => {
    const s = [st('upload', 'DONE'), st('parse', 'DONE', { pagesDone: 10, totalPages: 10 }), st('index', 'DONE', { chunks: 42 }),
      st('summary', 'DONE', { summaries: 3 }), st('table', 'RUNNING')]
    expect(docSource(s, 'table')).toBe('parse：10/10 頁')
    expect(docSource(s, 'upload')).toBeUndefined()
    // 來源還沒完成就不顯示
    expect(docSource([st('parse', 'RUNNING'), st('index', 'WAITING')], 'index')).toBeUndefined()
  })

  it('實際資料清單：上傳用檔名，其餘用後端樣本；排隊中或沒有樣本為空', () => {
    expect(docItems(st('upload', 'DONE', { file: '年報.pdf' }), undefined)).toEqual([{ id: 'file', title: '年報.pdf', sub: '原始檔已存入物件儲存' }])
    const samples = { index: [{ title: '第三章', sub: 'p.12・TEXT' }, { title: '第二章', sub: 'p.8・TEXT' }] }
    expect(docItems(st('index', 'RUNNING', { chunks: 2 }), samples).map((x) => x.title)).toEqual(['第三章', '第二章'])
    expect(docItems(st('index', 'QUEUED'), samples)).toEqual([])
    expect(docItems(st('table', 'DONE'), samples)).toEqual([])
  })

  it('清單的總數取該關的主要數量', () => {
    expect(docTotal(st('table', 'DONE', { tables: 4, facts: 120 }))).toBe(4)
    expect(docTotal(st('index', 'DONE', { chunks: 42 }))).toBe(42)
    expect(docTotal(st('upload', 'DONE'))).toBeUndefined()
  })
})

/** 文件處理完成後收成完成列。 */
describe('docCollapsed', () => {
  it('沒有進行中、沒重播、沒點關卡才收起', () => {
    expect(docCollapsed({ active: false, replaying: false, userPicked: false })).toBe(true)
    expect(docCollapsed({ active: true, replaying: false, userPicked: false })).toBe(false)
    expect(docCollapsed({ active: false, replaying: true, userPicked: false })).toBe(false)
    expect(docCollapsed({ active: false, replaying: false, userPicked: true })).toBe(false)
  })

  it('剛處理完的停留期間不收起', () => {
    expect(docCollapsed({ active: false, replaying: false, userPicked: false, holding: true })).toBe(false)
  })
})
