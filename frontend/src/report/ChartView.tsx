import { BarChart, LineChart, PieChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import * as echarts from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { useEffect, useMemo, useRef, useState } from 'react'

echarts.use([BarChart, LineChart, PieChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

/** 報告圖表的資料（與 catalog 的 Chart props 相同）。 */
export interface ChartProps {
  title: string
  kind: 'line' | 'bar' | 'horizontal-bar' | 'stacked-bar' | 'pie'
  unit: string | null
  categories: string[]
  series: { name: string; values: (number | null)[] }[]
}

/** 圖表配色（深淺色都看得清楚的分類色）。 */
const PALETTE = ['#6366f1', '#10b981', '#f59e0b', '#ec4899', '#0ea5e9', '#8b5cf6', '#ef4444', '#14b8a6']

/** 目前是否深色模式（跟著 <html class="dark"> 變）。 */
function useDark(): boolean {
  const [dark, setDark] = useState(() => document.documentElement.classList.contains('dark'))
  useEffect(() => {
    const ob = new MutationObserver(() => setDark(document.documentElement.classList.contains('dark')))
    ob.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] })
    return () => ob.disconnect()
  }, [])
  return dark
}

/** 依報告的圖表規格以 ECharts 重新製圖（不是原始圖片）。 */
export function ChartView({ chart, height = 300 }: { chart: ChartProps; height?: number }) {
  const dark = useDark()
  const option = useMemo(() => {
    const text = dark ? '#d4d4d8' : '#3f3f46'
    const grid = dark ? '#27272a' : '#e4e4e7'
    const unit = chart.unit ? ` ${chart.unit}` : ''
    const tooltip = { trigger: chart.kind === 'pie' ? 'item' : 'axis', valueFormatter: (v: unknown) => (v == null ? '—' : `${Number(v).toLocaleString()}${unit}`) }
    if (chart.kind === 'pie') {
      const s = chart.series[0]
      return {
        color: PALETTE,
        tooltip,
        legend: { bottom: 0, textStyle: { color: text } },
        series: [
          {
            type: 'pie',
            radius: ['42%', '70%'],
            itemStyle: { borderRadius: 6, borderColor: dark ? '#18181b' : '#fff', borderWidth: 2 },
            label: { color: text, formatter: '{b}\n{d}%' },
            data: chart.categories.map((c, i) => ({ name: c, value: s?.values[i] ?? 0 })),
          },
        ],
      }
    }
    const horizontal = chart.kind === 'horizontal-bar'
    const category = { type: 'category', data: chart.categories, axisLabel: { color: text, interval: 0, hideOverlap: true }, axisLine: { lineStyle: { color: grid } } }
    const value = { type: 'value', name: chart.unit ?? '', nameTextStyle: { color: text }, axisLabel: { color: text }, splitLine: { lineStyle: { color: grid } } }
    return {
      color: PALETTE,
      tooltip,
      legend: chart.series.length > 1 ? { top: 0, textStyle: { color: text } } : undefined,
      grid: { left: 8, right: 16, top: chart.series.length > 1 ? 36 : 16, bottom: 8, containLabel: true },
      xAxis: horizontal ? value : category,
      yAxis: horizontal ? { ...category, inverse: true } : value,
      animationDuration: 900,
      series: chart.series.map((s) => ({
        name: s.name,
        type: chart.kind === 'line' ? 'line' : 'bar',
        stack: chart.kind === 'stacked-bar' ? 'total' : undefined,
        smooth: chart.kind === 'line',
        symbolSize: 7,
        barMaxWidth: 36,
        itemStyle: chart.kind === 'line' ? undefined : { borderRadius: horizontal ? [0, 4, 4, 0] : [4, 4, 0, 0] },
        areaStyle: chart.kind === 'line' && chart.series.length === 1 ? { opacity: 0.12 } : undefined,
        label: chart.categories.length <= 8 && chart.kind !== 'line' && chart.kind !== 'stacked-bar'
          ? { show: true, position: horizontal ? 'right' : 'top', color: text, fontSize: 11 } : undefined,
        data: s.values,
      })),
    }
  }, [chart, dark])

  const ref = useRef<HTMLDivElement>(null)
  // ECharts 實例：掛載時建立、尺寸變動時重排、卸載時釋放；option 改變時整份替換
  useEffect(() => {
    if (!ref.current) return
    const chartInstance = echarts.init(ref.current)
    const ro = new ResizeObserver(() => chartInstance.resize())
    ro.observe(ref.current)
    chartInstance.setOption(option as echarts.EChartsCoreOption, true)
    return () => {
      ro.disconnect()
      chartInstance.dispose()
    }
  }, [option])

  return <div ref={ref} style={{ height }} role="img" aria-label={chart.title} />
}
