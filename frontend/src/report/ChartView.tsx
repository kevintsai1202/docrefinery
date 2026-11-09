import { BarChart, LineChart, PieChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import * as echarts from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { useEffect, useMemo, useRef, useState } from 'react'

echarts.use([BarChart, LineChart, PieChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

/** 報告圖表的資料（與 catalog 的 Chart props 相同）。 */
export interface ChartProps {
  title: string
  kind: 'line' | 'bar' | 'horizontal-bar' | 'stacked-bar' | 'pie' | 'area' | 'combo' | 'waterfall'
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
    if (chart.kind === 'waterfall') {
      // 瀑布圖：透明底（前面各項累計）＋本項數值；累計由畫面計算，資料只放各項本身的數值
      const vals = (chart.series[0]?.values ?? []).map((v) => v ?? 0)
      let acc = 0
      const base = vals.map((v) => {
        const b = v >= 0 ? acc : acc + v
        acc += v
        return b
      })
      return {
        color: PALETTE,
        tooltip: { ...tooltip, formatter: (ps: { dataIndex: number }[]) => `${chart.categories[ps[0].dataIndex]}：${vals[ps[0].dataIndex].toLocaleString()}${unit}` },
        grid: { left: 8, right: 16, top: 16, bottom: 8, containLabel: true },
        xAxis: { type: 'category', data: chart.categories, axisLabel: { color: text, interval: 0, hideOverlap: true }, axisLine: { lineStyle: { color: grid } } },
        yAxis: { type: 'value', name: chart.unit ?? '', nameTextStyle: { color: text }, axisLabel: { color: text }, splitLine: { lineStyle: { color: grid } } },
        series: [
          { type: 'bar', stack: 'w', itemStyle: { color: 'transparent' }, emphasis: { disabled: true }, data: base },
          {
            type: 'bar', stack: 'w', barMaxWidth: 40,
            itemStyle: { borderRadius: 4, color: (p: { dataIndex: number }) => (vals[p.dataIndex] >= 0 ? PALETTE[1] : PALETTE[6]) },
            label: { show: true, position: 'top', color: text, fontSize: 11, formatter: (p: { dataIndex: number }) => vals[p.dataIndex].toLocaleString() },
            data: vals.map((v) => Math.abs(v)),
          },
        ],
      }
    }
    const horizontal = chart.kind === 'horizontal-bar'
    const combo = chart.kind === 'combo'
    const category = { type: 'category', data: chart.categories, axisLabel: { color: text, interval: 0, hideOverlap: true }, axisLine: { lineStyle: { color: grid } } }
    const value = { type: 'value', name: chart.unit ?? '', nameTextStyle: { color: text }, axisLabel: { color: text }, splitLine: { lineStyle: { color: grid } } }
    return {
      color: PALETTE,
      tooltip,
      legend: chart.series.length > 1 ? { top: 0, textStyle: { color: text } } : undefined,
      grid: { left: 8, right: 16, top: chart.series.length > 1 ? 36 : 16, bottom: 8, containLabel: true },
      xAxis: horizontal ? value : category,
      // 雙軸：第一個數列（長條）用左軸，其餘（折線）用右軸
      yAxis: horizontal ? { ...category, inverse: true } : combo ? [value, { ...value, name: '', splitLine: { show: false } }] : value,
      animationDuration: 900,
      series: chart.series.map((s, i) => ({
        name: s.name,
        type: chart.kind === 'line' || chart.kind === 'area' || (combo && i > 0) ? 'line' : 'bar',
        yAxisIndex: combo && i > 0 ? 1 : 0,
        stack: chart.kind === 'stacked-bar' ? 'total' : undefined,
        smooth: chart.kind === 'line' || chart.kind === 'area' || combo,
        symbolSize: 7,
        barMaxWidth: 36,
        itemStyle: chart.kind === 'line' ? undefined : { borderRadius: horizontal ? [0, 4, 4, 0] : [4, 4, 0, 0] },
        areaStyle: chart.kind === 'area' ? { opacity: 0.25 } : chart.kind === 'line' && chart.series.length === 1 ? { opacity: 0.12 } : undefined,
        label: chart.categories.length <= 8 && (chart.kind === 'bar' || chart.kind === 'horizontal-bar' || (combo && i === 0))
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
