/**
 * 真實查詢一次，檢查圖文報告用了哪些元件（元件擴充後確認 LLM 版面沒有變差）。會花一次 LLM 費用。
 * 送出問題 → 輪詢到結束 → 列出報告元件種類與驗證說明 → 用瀏覽器打開這筆查詢截報告畫面。
 *
 * 用法（PowerShell 7，於 e2e 目錄）：node scripts/report-compose-check.mjs <專案 id> ["問題"]
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）。產出 ../logs/report-check.png
 */
import { chromium } from '@playwright/test';

const [project, q] = process.argv.slice(2);
const question = q ?? '比較 112 年與 113 年勞工對整體工作的滿意情形，各滿意程度有什麼變化？請整理重點並用圖表呈現';
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const res = await fetch(`${base}/api/v1/projects/${project}/query`, {
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ question, answers: null, strategy: null }),
});
const { runId } = await res.json();
console.log(`run ${runId}`);
let view;
for (let i = 0; i < 120; i++) {
  await new Promise((r) => setTimeout(r, 5000));
  view = await (await fetch(`${base}/api/v1/query-runs/${runId}`)).json();
  if (view.run.status !== 'RUNNING') break;
}
console.log(`狀態 ${view.run.status}`);
const spec = view.outcome?.report;
if (spec) {
  const types = Object.values(spec.elements).map((e) => e.type);
  const count = types.reduce((m, t) => ({ ...m, [t]: (m[t] ?? 0) + 1 }), {});
  console.log(`報告元件：${JSON.stringify(count)}`);
  const root = spec.elements[spec.root].props;
  console.log(`版型：${root.templateName ?? '自由版型'}（${root.template ?? '-'}）`);
}
const report = view.steps.find((s) => s.action === 'report');
console.log(`驗證說明：${report?.detail?.note ?? JSON.stringify(report?.detail ?? {})}`);

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1600, height: 1000 } });
await page.goto(`${base}/app/ask?project=${project}&run=${runId}`);
await page.locator('section[aria-label="結果"]').waitFor({ timeout: 30000 });
await page.waitForTimeout(2500);
await page.locator('section[aria-label="結果"]').screenshot({ path: process.env.SHOT ?? '../logs/report-check.png' });
await browser.close();
