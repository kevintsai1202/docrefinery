import { defineCatalog } from '@json-render/core'
import { schema } from '@json-render/react/schema'
import { z } from 'zod'

/**
 * 查詢圖文報告的元件目錄（json-render）。LLM 只能用這些元件排版面；後端 `ReportSpec` 以同樣的規則驗證
 * （元件種類、必要欄位、圖表／關鍵數字／表格的數值須出現在引用的資料〔n〕中），改這裡要同步改後端。
 *
 * 引用：`source` 是送進回答的資料編號（與回答中的〔n〕相同）。
 */

/** 引用的資料編號（1 起算）。 */
const sourceRef = z.number().int().min(1)

export const catalog = defineCatalog(schema, {
  components: {
    Report: {
      props: z.object({
        title: z.string(),
        summary: z.string().nullable(),
      }),
      description: '報告根節點：標題與一兩句總結，子元素依序排列（Section 或其他內容）',
    },
    Section: {
      props: z.object({ title: z.string() }),
      description: '一個段落主題，子元素為 Paragraph、Chart、KeyFigures、DataTable、Figure、Callout',
    },
    Paragraph: {
      props: z.object({ text: z.string() }),
      description: '文字段落；句末以〔n〕標註依據的資料編號，數字照資料原文',
    },
    KeyFigures: {
      props: z.object({
        items: z.array(
          z.object({
            label: z.string(),
            value: z.number(),
            unit: z.string().nullable(),
            source: sourceRef,
          }),
        ),
      }),
      description: '2～4 個關鍵數字卡；value 必須是資料〔source〕中出現的數字',
    },
    Chart: {
      props: z.object({
        title: z.string(),
        kind: z.enum(['line', 'bar', 'horizontal-bar', 'stacked-bar', 'pie']),
        unit: z.string().nullable(),
        categories: z.array(z.string()),
        series: z.array(z.object({ name: z.string(), values: z.array(z.number().nullable()) })),
        source: z.array(sourceRef),
      }),
      description:
        '重新整理資料後的圖表：時間趨勢用 line、類別比較用 bar（類別名稱長用 horizontal-bar）、組成用 stacked-bar 或 pie（只一個 series）。'
        + 'categories 是橫軸類別，每個 series 的 values 與 categories 一一對應；每個數值都必須出現在 source 列出的資料中',
    },
    DataTable: {
      props: z.object({
        title: z.string(),
        columns: z.array(z.string()),
        rows: z.array(z.array(z.string())),
        source: z.array(sourceRef),
      }),
      description: '重新整理的精簡表格（只放回答需要的列與欄）；數字必須出現在 source 列出的資料中',
    },
    Figure: {
      props: z.object({ source: sourceRef, caption: z.string().nullable() }),
      description: '顯示原始圖片：只能引用種類為圖片（IMAGE）的資料，而且是照片、示意圖這類無法改畫成圖表的純圖',
    },
    Callout: {
      props: z.object({ tone: z.enum(['info', 'warn']), text: z.string() }),
      description: '提示框：資料限制、口徑差異、依據不足等（warn）或補充說明（info）',
    },
  },
  actions: {},
})

/** 允許的元件種類（給測試與後端對照）。 */
export const COMPONENT_TYPES = Object.keys(catalog.data.components) as (keyof typeof catalog.data.components)[]
