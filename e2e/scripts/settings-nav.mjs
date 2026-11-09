/**
 * 從專案工作區（查詢、文件等分頁）用左側導覽切到「設定」，確認畫面有出來（不是白畫面），並記錄頁面錯誤與失敗的請求。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中）：
 *   node scripts/settings-nav.mjs <專案 id>
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）。
 */
import { chromium } from '@playwright/test';

const [project] = process.argv.slice(2);
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1400, height: 900 } });
const problems = [];
page.on('pageerror', (e) => problems.push(`頁面錯誤：${e.message}`));
page.on('console', (m) => m.type() === 'error' && problems.push(`console：${m.text()}`));
page.on('requestfailed', (r) => problems.push(`請求失敗：${r.url()}`));
page.on('response', (r) => r.status() >= 400 && problems.push(`HTTP ${r.status()}：${r.url()}`));

for (const tab of ['query', 'documents', 'graph']) {
  await page.goto(`${base}/app/projects/${project}/${tab}`);
  await page.waitForTimeout(2500);
  await page.getByRole('link', { name: '設定' }).click();
  await page.waitForTimeout(2500);
  const text = (await page.locator('main').innerText().catch(() => '')).trim();
  console.log(`${tab} → 設定：main 文字 ${text.length} 字；網址 ${page.url()}`);
  await page.screenshot({ path: `../logs/settings-from-${tab}.png` });
}

// 模擬「部署後的舊分頁」：設定頁程式檔第一次載入失敗（舊檔名已不存在），應自動重新載入而不是白畫面。
// 需對建置後的成品跑（開發伺服器沒有分檔）。
const fresh = await browser.newPage({ viewport: { width: 1400, height: 900 } });
let failed = 0;
await fresh.route(/\/assets\/SettingsPage-.*\.js$/, (r) => (failed++ === 0 ? r.fulfill({ status: 404, body: '' }) : r.continue()));
await fresh.goto(`${base}/app/projects/${project}/query`);
await fresh.waitForTimeout(2500);
await fresh.getByRole('link', { name: '設定' }).click();
await fresh.waitForTimeout(5000);
const len = (await fresh.locator('main').innerText().catch(() => '')).trim().length;
console.log(`設定頁程式檔載入失敗 ${failed} 次後：main 文字 ${len} 字（${len > 100 ? '已恢復' : '白畫面'}）`);
await fresh.screenshot({ path: '../logs/settings-stale-chunk.png' });

console.log(problems.length ? problems.join('\n') : '沒有頁面錯誤');
await browser.close();
