/**
 * 產生圖文報告元件目錄的說明（只含 LLM 可用的元件）與後端驗證規則 report-catalog.json（取自 json-render 的 catalog.prompt() 元件清單段落），寫到 api 的資源檔，
 * 後端 `ReportComposer` 讀取後放進 LLM 提示。改了 src/report/catalog.ts 要重跑：
 *   cd frontend; npx tsx scripts/catalog-prompt.ts
 *
 * 只取元件清單一段：json-render 的通用提示含 state、repeat、「放入逼真的範例資料」等規則，
 * 與「數字只能照抄資料」衝突，所以輸出格式與規則由後端提示詞自行規定（flat spec JSON）。
 */
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { COMPONENT_TYPES, llmCatalog, RULES } from '../src/report/catalog'

const here = dirname(fileURLToPath(import.meta.url))
const out = resolve(here, '../../api/src/main/resources/prompts/report-catalog.txt')
const full = llmCatalog.prompt()
const start = full.indexOf('AVAILABLE COMPONENTS (')
const end = full.indexOf('AVAILABLE ACTIONS')
if (start < 0 || end < 0) {
  throw new Error('json-render 提示格式改變，找不到元件清單段落')
}
const text = `${full.slice(start, end).trim()}\n`
mkdirSync(dirname(out), { recursive: true })
writeFileSync(out, text, 'utf8')
console.log(`已寫入 ${out}（${text.length} 字元，LLM 可用 ${Object.values(RULES).filter((r) => r.llm).length} 種元件）`)

// 後端驗證規則（ReportSpec 啟動時讀取）：元件清單與每種元件的文字欄位、數值路徑、引用欄位、列舉值
const rulesOut = resolve(here, '../../api/src/main/resources/prompts/report-catalog.json')
writeFileSync(rulesOut, `${JSON.stringify({ types: COMPONENT_TYPES, rules: RULES }, null, 2)}
`, 'utf8')
console.log(`已寫入 ${rulesOut}（${COMPONENT_TYPES.length} 種元件）`)
