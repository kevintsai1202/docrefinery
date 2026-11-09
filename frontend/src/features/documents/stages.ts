import type { PipelineStep, StepState } from '@/components/pipeline/Pipeline'
import type { TimelineStage } from '@/lib/admin'

/** 時間軸狀態 → 流水線節點狀態（等待前一步與排隊都算排隊）。 */
export function stepState(status: string): StepState {
  switch (status) {
    case 'RUNNING':
      return 'running'
    case 'DONE':
      return 'done'
    case 'FAILED':
      return 'failed'
    case 'SKIPPED':
      return 'skipped'
    default:
      return 'queued'
  }
}

/** 各階段完成後的一行成果（例如「42 塊」「3 表・120 筆」）。 */
export function stageDetail(s: TimelineStage): string | undefined {
  const c = s.counts ?? {}
  const n = (k: string) => Number(c[k] ?? 0)
  switch (s.stage) {
    case 'upload':
      return '已上傳'
    case 'parse':
      return `${n('pagesDone')}/${n('totalPages')} 頁`
    case 'index':
      return `${n('chunks')} 塊`
    case 'digest':
      return `${n('sections')} 章節${n('review') ? `・待審 ${n('review')}` : ''}`
    case 'classify':
      return `${n('chunks')} 塊${n('review') ? `・待審 ${n('review')}` : ''}`
    case 'summary':
      return `${n('summaries')} 篇`
    case 'table':
      return `${n('tables')} 表・${n('facts')} 筆`
    case 'align':
      return `${n('categorized')} 表歸類`
    default:
      return undefined
  }
}

/** 時間軸 → 流水線節點。 */
export function toSteps(stages: TimelineStage[]): PipelineStep[] {
  return stages.map((s) => ({ key: s.stage, label: s.label, state: stepState(s.status), detail: stageDetail(s) }))
}

/** 是否還有進行中或等待中的階段（決定要不要持續更新）。 */
export function active(stages: TimelineStage[] | undefined): boolean {
  return (stages ?? []).some((s) => ['RUNNING', 'QUEUED', 'WAITING', 'PENDING'].includes(s.status))
}

/** 整體進度 0～1（完成或略過的階段比例）。 */
export function progress(stages: TimelineStage[] | undefined): number {
  if (!stages?.length) return 0
  return stages.filter((s) => s.status === 'DONE' || s.status === 'SKIPPED').length / stages.length
}

/**
 * 文件卡的狀態文字：執行中的階段「〇〇中」、失敗「〇〇失敗」、還在等的「〇〇排隊中」，都沒有才是「處理完成」。
 * 時間軸還沒載入時為「讀取中…」。
 */
export function cardStatus(stages: TimelineStage[] | undefined): string {
  if (!stages) return '讀取中…'
  const running = stages.find((s) => s.status === 'RUNNING')
  if (running) return `${running.label}中`
  const failed = stages.find((s) => s.status === 'FAILED')
  if (failed) return `${failed.label}失敗`
  const waiting = stages.find((s) => ['QUEUED', 'WAITING', 'PENDING'].includes(s.status))
  if (waiting) return `${waiting.label}排隊中`
  return '處理完成'
}
