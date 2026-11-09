import { describe, expect, it } from 'vitest'
import type { TimelineStage } from '@/lib/admin'
import { DOC_CAPTION, docTokens, replayTimeline } from './docLanes'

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
