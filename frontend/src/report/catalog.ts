import { defineCatalog } from '@json-render/core'
import { schema } from '@json-render/react/schema'
import { z } from 'zod'

/**
 * 查詢圖文報告的元件目錄（json-render），共 24 種。這裡是唯一來源：
 * - 給 LLM 的元件說明由 scripts/catalog-prompt.ts 產生（只含 LLM_TYPES）；
 * - 後端 `ReportSpec` 的驗證規則由同一支腳本輸出成 report-catalog.json（RULES）；
 * - 之後的樣板編輯器屬性表單也由這裡的 zod 結構產生。
 * 改這裡要重跑 `npx tsx scripts/catalog-prompt.ts`。
 *
 * 引用：`source` 是送進回答的資料編號（與回答中的〔n〕相同）。
 * 數字原則：所有數字都必須照抄自引用資料；差額、百分比、累計等衍生值由畫面計算，元件不收這類欄位。
 */

/** 引用的資料編號（1 起算）。 */
const sourceRef = z.number().int().min(1)
const sources = z.array(sourceRef)
const unit = z.string().nullable()

const components = {
  // ───── 版面 ─────
  Report: {
    props: z.object({
      title: z.string(),
      summary: z.string().nullable(),
      /** 用了哪個樣板（後端在驗證後填入，LLM 不用寫） */
      template: z.string().nullable().optional(),
      templateName: z.string().nullable().optional(),
    }),
    description: '報告根節點：標題與一兩句總結，子元素依序排列（Section 或其他內容）；template、templateName 不用填',
  },
  Section: {
    props: z.object({ title: z.string() }),
    description: '一個段落主題，子元素為其他內容元件',
  },
  Columns: {
    props: z.object({ count: z.number().int().min(2).max(3) }),
    description: '並排 2～3 欄，子元素依序放進各欄（樣板用）',
  },
  Slide: {
    props: z.object({
      title: z.string().nullable(),
      layout: z.enum(['title', 'title-content', 'two-column', 'figures']),
      transition: z.enum(['fade', 'slide', 'zoom']),
    }),
    description: '投影片的一頁（樣板用）：layout 決定版型，transition 是換頁效果；子元素可設 reveal 依序出現',
  },
  Divider: { props: z.object({}), description: '分隔線（樣板用）' },
  // ───── 文字 ─────
  Paragraph: {
    props: z.object({ text: z.string() }),
    description: '文字段落；句末以〔n〕標註依據的資料編號，數字照資料原文',
  },
  Callout: {
    props: z.object({ tone: z.enum(['info', 'warn']), text: z.string() }),
    description: '提示框：資料限制、口徑差異、依據不足等（warn）或補充說明（info）',
  },
  Highlights: {
    props: z.object({ items: z.array(z.object({ title: z.string(), text: z.string() })).min(1) }),
    description: '2～5 個重點條列（每點一個短標題＋一句說明，說明照回答原文並標〔n〕）',
  },
  Quote: {
    props: z.object({ text: z.string(), source: sourceRef }),
    description: '引用原文的一句話（必須照抄資料〔source〕的原文），適合關鍵結論',
  },
  Steps: {
    props: z.object({ items: z.array(z.object({ title: z.string(), text: z.string() })).min(1) }),
    description: '流程或步驟（調查方法、計算方式、辦理程序），依序編號顯示',
  },
  Footnote: {
    props: z.object({ text: z.string() }),
    description: '註腳（樣板用）：資料口徑、四捨五入等小字說明',
  },
  // ───── 數字 ─────
  KeyFigures: {
    props: z.object({
      items: z.array(z.object({ label: z.string(), value: z.number(), unit, source: sourceRef })),
    }),
    description: '2～4 個關鍵數字卡；value 必須是資料〔source〕中出現的數字',
  },
  Delta: {
    props: z.object({
      label: z.string(),
      before: z.object({ label: z.string(), value: z.number() }),
      after: z.object({ label: z.string(), value: z.number() }),
      unit,
      source: sourceRef,
    }),
    description: '前後兩期的增減（例如 112 年 26.5% → 113 年 29.1%）；before／after 的 value 都要照抄資料，增減與箭頭由畫面計算，不要自己算差額',
  },
  Gauge: {
    props: z.object({ label: z.string(), value: z.number(), max: z.number(), unit, source: sourceRef }),
    description: '單一比例或達成率的環形圖（例如滿意比率 74.6／100）；value 照抄資料，max 通常是 100',
  },
  Ranking: {
    props: z.object({ title: z.string(), unit, items: z.array(z.object({ label: z.string(), value: z.number() })).min(2), source: sources }),
    description: '排行榜（依數值由高到低排列，前三名醒目）；每個 value 都要出現在 source 資料中',
  },
  Progress: {
    props: z.object({ title: z.string(), unit, max: z.number(), items: z.array(z.object({ label: z.string(), value: z.number() })).min(1), source: sources }),
    description: '多項比例條（例如各類別占比，max 通常是 100）；每個 value 都要出現在 source 資料中',
  },
  // ───── 圖表 ─────
  Chart: {
    props: z.object({
      title: z.string(),
      kind: z.enum(['line', 'bar', 'horizontal-bar', 'stacked-bar', 'pie', 'area', 'combo', 'waterfall']),
      unit,
      categories: z.array(z.string()),
      series: z.array(z.object({ name: z.string(), values: z.array(z.number().nullable()) })),
      source: sources,
    }),
    description:
      '重新整理資料後的圖表：時間趨勢用 line 或 area、類別比較用 bar（類別名稱長用 horizontal-bar）、組成用 stacked-bar 或 pie（只一個 series）、'
      + '兩種量級不同的數列用 combo（第一個 series 畫長條、其餘畫折線右軸）、各項增減拆解用 waterfall（只一個 series，values 是各項本身的數值）。'
      + 'categories 是橫軸類別，每個 series 的 values 與 categories 一一對應；每個數值都必須出現在 source 列出的資料中',
  },
  Heatmap: {
    props: z.object({
      title: z.string(),
      unit,
      rows: z.array(z.string()).min(1),
      columns: z.array(z.string()).min(1),
      values: z.array(z.array(z.number().nullable())).min(1),
      source: sources,
    }),
    description: '熱度表（列×欄，例如類別×年度），顏色深淺表示數值；values[i][j] 對應 rows[i]、columns[j]，每個數值都要出現在 source 資料中',
  },
  RegionMap: {
    props: z.object({ title: z.string(), unit, items: z.array(z.object({ region: z.string(), value: z.number() })).min(1), source: sources }),
    description: '臺灣縣市方格地圖，依數值著色；region 用縣市名稱（臺北市、新北市…），每個 value 都要出現在 source 資料中',
  },
  // ───── 表格與來源 ─────
  DataTable: {
    props: z.object({ title: z.string(), columns: z.array(z.string()), rows: z.array(z.array(z.string())), source: sources }),
    description: '重新整理的精簡表格（只放回答需要的列與欄）；數字必須出現在 source 列出的資料中',
  },
  Comparison: {
    props: z.object({
      left: z.object({ title: z.string(), points: z.array(z.string()).min(1) }),
      right: z.object({ title: z.string(), points: z.array(z.string()).min(1) }),
    }),
    description: '左右兩欄對照（兩期、兩份文件、兩個群體的說法），每點一句並標〔n〕',
  },
  Timeline: {
    props: z.object({ items: z.array(z.object({ date: z.string(), title: z.string(), text: z.string() })).min(2) }),
    description: '時間軸（依年度或日期排列的事件、政策、調查），text 照回答原文並標〔n〕',
  },
  Figure: {
    props: z.object({ source: sourceRef, caption: z.string().nullable() }),
    description: '顯示原始圖片：只能引用種類為圖片（IMAGE）的資料，而且是照片、示意圖這類無法改畫成圖表的純圖',
  },
  SourceList: { props: z.object({}), description: '列出本報告引用的所有資料來源（樣板用）' },
}

export type ComponentType = keyof typeof components

export const catalog = defineCatalog(schema, { components, actions: {} })

/** 允許的元件種類（給測試與後端對照）。 */
export const COMPONENT_TYPES = Object.keys(components) as ComponentType[]

/** 版面類只給樣板與編輯器用；LLM 自由排版時看不到（避免提示過長、亂用版面元件）。 */
const TEMPLATE_ONLY: ComponentType[] = ['Columns', 'Slide', 'Divider', 'Footnote', 'SourceList']
export const LLM_TYPES = COMPONENT_TYPES.filter((t) => !TEMPLATE_ONLY.includes(t))

/** 給 LLM 的目錄（只含 LLM_TYPES）。 */
export const llmCatalog = defineCatalog(schema, {
  components: Object.fromEntries(LLM_TYPES.map((t) => [t, components[t]])) as typeof components,
  actions: {},
})

/**
 * 後端驗證規則（輸出到 report-catalog.json）：
 * - text：必填的非空文字欄位；
 * - numbers：數值欄位路徑（`a.b`、`items[].value`、`values[][]`），每個數值都必須出現在引用資料中；
 * - source：引用欄位（數字型元件必填）；
 * - enums：列舉欄位的允許值；
 * - llm：LLM 自由排版能否使用。
 * 舊有 8 種元件（Report…Figure）後端另有手寫驗證，這裡的規則給新元件用，同時作為兩邊清單一致的依據。
 */
export interface Rule {
  text: string[]
  numbers: string[]
  source: string | null
  enums: Record<string, string[]>
  llm: boolean
}

const r = (text: string[], numbers: string[] = [], source: string | null = null, enums: Record<string, string[]> = {}): Omit<Rule, 'llm'> => ({ text, numbers, source, enums })

const BASE_RULES: Record<ComponentType, Omit<Rule, 'llm'>> = {
  Report: r(['title']),
  Section: r(['title']),
  Columns: r([]),
  Slide: r([], [], null, { layout: ['title', 'title-content', 'two-column', 'figures'], transition: ['fade', 'slide', 'zoom'] }),
  Divider: r([]),
  Paragraph: r(['text']),
  Callout: r(['text'], [], null, { tone: ['info', 'warn'] }),
  Highlights: r([]),
  Quote: r(['text'], [], 'source'),
  Steps: r([]),
  Footnote: r(['text']),
  KeyFigures: r([], ['items[].value'], 'items[].source'),
  Delta: r(['label'], ['before.value', 'after.value'], 'source'),
  Gauge: r(['label'], ['value'], 'source'),
  Ranking: r(['title'], ['items[].value'], 'source'),
  Progress: r(['title'], ['items[].value'], 'source'),
  Chart: r(['title'], ['series[].values[]'], 'source'),
  Heatmap: r(['title'], ['values[][]'], 'source'),
  RegionMap: r(['title'], ['items[].value'], 'source'),
  DataTable: r(['title'], [], 'source'),
  Comparison: r([]),
  Timeline: r([]),
  Figure: r([], [], 'source'),
  SourceList: r([]),
}

export const RULES = Object.fromEntries(
  COMPONENT_TYPES.map((t) => [t, { ...BASE_RULES[t], llm: LLM_TYPES.includes(t) }]),
) as Record<ComponentType, Rule>
