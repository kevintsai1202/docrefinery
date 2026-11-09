/**
 * 點報告中「表格重點」來源的引用，側邊明細要顯示可讀的卡片（各欄合計、分組最高最低），不是原始 JSON（2026-11-10 使用者回報）。
 * 找最近一筆有 TABLE_SUMMARY 來源的查詢 → 打開 → 從相關資料點那個來源 → 檢查側邊。
 *
 * 用法（PowerShell 7，於 e2e 目錄）：node scripts/table-summary-drawer.mjs <專案 id>
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）。產出 ../logs/table-summary-drawer.png
 */
import { chromium } from '@playwright/test';

const [project] = process.argv.slice(2);
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';
const runs = await (await fetch(`${base}/api/v1/projects/${project}/query-runs`)).json();
let target = null;
for (const r of runs.filter((x) => x.status === 'ANSWERED')) {
  const v = await (await fetch(`${base}/api/v1/query-runs/${r.id}`)).json();
  const s = (v.outcome?.sources ?? []).find((x) => x.kind === 'TABLE_SUMMARY');
  if (s && (!process.env.RUN || r.id === process.env.RUN)) { target = { run: r.id, n: s.n, label: s.label ?? s.sourceName ?? '' }; break; }
}
if (!target) throw new Error('找不到有表格重點來源的查詢');
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1500, height: 950 } });
await page.goto(`${base}/app/ask?project=${project}&run=${target.run}`);
await page.locator('section[aria-label="結果"]').waitFor({ timeout: 30000 });
// 同一張表可能有區塊與表格重點兩個來源，逐一點開，直到側邊標題是目標編號〔n〕
const hits = page.locator('aside[aria-label="關聯資料"] button').filter({ hasText: target.label.slice(0, 12) });
for (let i = 0; i < await hits.count(); i++) {
  await hits.nth(i).click();
  await page.getByRole('dialog').waitFor();
  if ((await page.getByRole('dialog').innerText()).includes(`〔${target.n}〕`)) break;
  await page.keyboard.press('Escape');
  await page.waitForTimeout(400);
}
const drawer = page.getByRole('dialog');
await drawer.waitFor();
await page.waitForTimeout(800);
const cards = await drawer.getByLabel('表格重點').count();
const text = await drawer.innerText();
console.log(cards ? '通過：顯示表格重點卡片' : '失敗：沒有卡片');
console.log(text.includes('"columns"') ? '失敗：仍顯示 JSON' : '通過：沒有原始 JSON');
await page.screenshot({ path: '../logs/table-summary-drawer.png' });
await browser.close();
