import { describe, expect, it } from 'vitest'
import type { TimelineStage } from '@/lib/admin'
import { active, cardStatus, progress, toSteps } from './stages'

const stage = (s: Partial<TimelineStage>): TimelineStage => ({ stage: 'x', label: 'x', status: 'DONE', rawStatus: '', counts: {}, startedAt: null, error: null, ...s })

/** 時間軸 → 流水線：狀態對應、成果摘要、是否還在處理、整體進度。 */
describe('documents stages', () => {
  it('狀態對應與成果摘要', () => {
    const steps = toSteps([
      stage({ stage: 'parse', status: 'DONE', counts: { pagesDone: 3, totalPages: 3 } }),
      stage({ stage: 'index', status: 'RUNNING' }),
      stage({ stage: 'table', status: 'WAITING' }),
      stage({ stage: 'classify', status: 'SKIPPED' }),
      stage({ stage: 'digest', status: 'FAILED' }),
    ])
    expect(steps.map((s) => s.state)).toEqual(['done', 'running', 'queued', 'skipped', 'failed'])
    expect(steps[0].detail).toBe('3/3 頁')
  })

  it('還有等待或執行中才持續更新；進度算完成與略過', () => {
    const stages = [stage({ status: 'DONE' }), stage({ status: 'SKIPPED' }), stage({ status: 'WAITING' }), stage({ status: 'DONE' })]
    expect(active(stages)).toBe(true)
    expect(active([stage({ status: 'DONE' })])).toBe(false)
    expect(progress(stages)).toBe(0.75)
  })

  it('cardStatus：執行中、失敗、排隊中、完成、讀取中', () => {
    expect(cardStatus(undefined)).toBe('讀取中…')
    expect(cardStatus([stage({ label: '解析', status: 'RUNNING' })])).toBe('解析中')
    expect(cardStatus([stage({ label: '解析', status: 'FAILED' })])).toBe('解析失敗')
    expect(cardStatus([stage({ status: 'DONE' }), stage({ label: '解析', status: 'QUEUED' })])).toBe('解析排隊中')
    expect(cardStatus([stage({ status: 'DONE' }), stage({ status: 'SKIPPED' })])).toBe('處理完成')
  })
})
