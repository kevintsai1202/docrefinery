/**
 * d3-force-3d（MIT）沒有附型別；只宣告圖譜版面用到的部分。
 * API 與 d3-force 相同，forceSimulation 第二個參數為維度。
 */
declare module 'd3-force-3d' {
  /** 模擬中的節點（模擬會寫入座標與速度）。 */
  export interface SimNode {
    id: string
    x?: number
    y?: number
    z?: number
    /** 固定座標（設了就不移動） */
    fx?: number
    fy?: number
    fz?: number
    index?: number
  }
  export interface SimLink {
    source: string | SimNode
    target: string | SimNode
  }
  export interface Force {
    (alpha: number): void
  }
  export interface Simulation<N extends SimNode> {
    force(name: string, force: Force | null): Simulation<N>
    stop(): Simulation<N>
    tick(iterations?: number): Simulation<N>
    randomSource(source: () => number): Simulation<N>
    nodes(): N[]
  }
  export function forceSimulation<N extends SimNode>(nodes: N[], numDimensions?: number): Simulation<N>
  export function forceLink<N extends SimNode>(links: SimLink[]): Force & {
    id(fn: (n: N) => string): Force & { distance(d: number): Force }
  }
  export function forceManyBody(): Force & { strength(s: number): Force }
  export function forceCenter(): Force
  export function forceX(x?: number): Force & { strength(s: number): Force }
  export function forceY(y?: number): Force & { strength(s: number): Force }
  export function forceZ(z?: number): Force & { strength(s: number): Force }
}
