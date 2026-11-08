import { describe, expect, it } from 'vitest'
import type { RunView, Step } from '@/lib/query'
import { stages } from './flow'

/** 後端步驟對應畫面階段：進行中、完成、略過、下一階段預先顯示為執行中。 */
function view(status: string, steps: Partial<Step>[]): RunView {
  return {
    run: { id: 'r', projectId: 'p', question: 'q', answersJson: null, status, questionType: null, strategy: null, error: null, createdAt: '', finishedAt: null },
    outcome: null,
    steps: steps.map((s, i) => ({
      ordinal: i + 1,
      label: '',
      detail: {},
      startedAt: '2026-11-09T00:00:00Z',
      finishedAt: s.status === 'DONE' ? '2026-11-09T00:00:01.500Z' : null,
      action: '',
      status: 'DONE',
      ...s,
    })) as Step[],
  }
}

describe('stages', () => {
  it('執行中：完成的顯示成果，下一個階段顯示執行中，其餘排隊', () => {
    const s = stages(view('RUNNING', [
      { action: 'analyze', status: 'DONE', detail: { type: 'FACT' } },
      { action: 'choose-strategy', status: 'DONE', detail: { strategy: 'precise' } },
    ]))
    expect(s.map((x) => x.state)).toEqual(['done', 'done', 'running', 'queued', 'queued', 'queued', 'queued'])
    expect(s[0].detail).toBe('查數字')
    expect(s[0].durationMs).toBe(1500)
  })

  it('檢索完成後擴展也完成，顯示區塊數與文件數', () => {
    const s = stages(view('RUNNING', [
      { action: 'analyze' },
      { action: 'choose-strategy' },
      {
        action: 'retrieve',
        detail: {
          hits: [{ chunkId: 'a', documentId: 'd1' }, { chunkId: 'b', documentId: 'd2' }],
          items: [{ documentId: 'd1', tokens: 1 }, { documentId: 'd1', tokens: 1 }, { documentId: 'd2', tokens: 1 }],
        },
      },
    ]))
    expect(s[2]).toMatchObject({ state: 'done', detail: '2 個區塊' })
    expect(s[3]).toMatchObject({ state: 'done', detail: '2 份文件' })
    expect(s[4].state).toBe('running')
  })

  it('反問結束：沒執行的階段顯示略過；失敗的步驟標失敗', () => {
    const clarify = stages(view('CLARIFY', [{ action: 'analyze' }]))
    expect(clarify.slice(1).every((x) => x.state === 'skipped')).toBe(true)
    const failed = stages(view('FAILED', [{ action: 'analyze' }, { action: 'choose-strategy', status: 'FAILED' }]))
    expect(failed[1].state).toBe('failed')
  })
})
