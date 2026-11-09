/**
 * 加產一份：在既有查詢的結果頁按「加產一份」→ 勾一個範本 → 等背景產生完成 → 切到新分頁截圖。
 * 會花一次 LLM 費用（重新排版，不重新檢索）。已產生過同一範本時改按「重新產生」不會發生，直接檢查分頁。
 *
 * 用法（PowerShell 7，於 e2e 目錄）：node scripts/renditions.mjs <專案 id> <查詢 id> [範本名稱，預設「自由版型」]
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）。產出 ../logs/renditions.png
 */
import { chromium } from '@playwright/test';

const [project, run, name = '自由版型'] = process.argv.slice(2);
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1600, height: 1100 } });
const errors = [];
page.on('pageerror', (e) => errors.push(e.message));
await page.goto(`${base}/app/ask?project=${project}&run=${run}`);
const tabs = page.getByRole('tablist', { name: '產出' });
await tabs.waitFor({ timeout: 30000 });
console.log(`原有分頁：${(await tabs.getByRole('tab').allInnerTexts()).join('｜')}`);

if (!(await tabs.getByRole('tab', { name: new RegExp(name) }).count())) {
  await page.getByRole('button', { name: /加產一份/ }).click();
  await page.getByRole('checkbox', { name: new RegExp(name) }).check();
  await page.getByRole('button', { name: /產生 1 份/ }).click();
}
const tab = tabs.getByRole('tab', { name: new RegExp(name) });
await tab.waitFor();
await tab.click();
// 等背景產生（每 3 秒更新一次；最多 4 分鐘）
const t0 = Date.now();
while (Date.now() - t0 < 240000) {
  if (await page.getByText(/排隊中|正在照/).count() === 0) break;
  await page.waitForTimeout(3000);
}
const failed = await page.getByText(/沒有產生成功/).count();
console.log(failed ? `失敗：${await page.getByText(/沒有產生成功/).innerText()}` : `通過：「${name}」已產生（${Math.round((Date.now() - t0) / 1000)} 秒）`);
await page.waitForTimeout(1500);
await page.locator('section[aria-label="結果"]').screenshot({ path: '../logs/renditions.png' });
console.log(`分頁：${(await tabs.getByRole('tab').allInnerTexts()).join('｜')}`);
console.log(errors.length ? `頁面錯誤：${errors.join('｜')}` : '通過：沒有頁面錯誤');
await browser.close();
