import { type Spec, validateSpec } from '@json-render/core'
import { JSONUIProvider, Renderer } from '@json-render/react'
import { Component, type ReactNode } from 'react'
import { ReportContext, type ReportEnv, registry } from './registry'

/** 元件渲染出錯時改顯示後備內容（例如文字回答），不讓整頁壞掉。 */
class Boundary extends Component<{ fallback: ReactNode; children: ReactNode }, { failed: boolean }> {
  state = { failed: false }
  static getDerivedStateFromError() {
    return { failed: true }
  }
  render() {
    return this.state.failed ? this.props.fallback : this.props.children
  }
}

/**
 * 圖文報告：以 json-render 依元件目錄渲染後端驗證過的版面；版面結構不合法或渲染失敗時顯示 fallback。
 */
export function ReportView({ spec, env, fallback }: { spec: Spec; env: ReportEnv; fallback: ReactNode }) {
  const { valid } = validateSpec(spec)
  if (!valid) return <>{fallback}</>
  return (
    <Boundary fallback={fallback}>
      <ReportContext.Provider value={env}>
        {/* JSONUIProvider 一次提供 state、visibility、action 等 context（Renderer 需要） */}
        <JSONUIProvider registry={registry} initialState={{}}>
          <Renderer spec={spec} registry={registry} />
        </JSONUIProvider>
      </ReportContext.Provider>
    </Boundary>
  )
}
