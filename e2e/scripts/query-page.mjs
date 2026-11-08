/**
 * 查詢頁：輸入會被反問的問題 → 點第一個選項 → 等回答與來源出現 → 截整頁。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中）：
 *   node scripts/query-page.mjs <projectId> "<問題>" ../logs/query-page
 * 產出：../logs/query-page.png
 */
import { chromium } from '@playwright/test';

const [projectId, question = '女性未參與勞動的主要原因是什麼？', prefix = '../logs/query-page'] = process.argv.slice(2);
if (!projectId) {
  console.error('用法：node scripts/query-page.mjs <projectId> "<問題>" <輸出前綴>');
  process.exit(1);
}
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1200, height: 1000 } });
// 頁面錯誤與主控台訊息印出來，失敗時好查
page.on('pageerror', (e) => console.log(`頁面錯誤：${e.message}`));
page.on('console', (m) => { if (m.type() === 'error') console.log(`主控台：${m.text()}`); });
await page.goto(`${base}/projects/query.html?project=${encodeURIComponent(projectId)}`);
await page.locator('#question').fill(question);
await page.locator('#askBtn').click();
// 反問（缺期間時）或直接回答，先等其中之一
await Promise.race([
  page.locator('#clarifyPanel:not([hidden])').waitFor({ timeout: 120000 }),
  page.locator('#answerPanel:not([hidden])').waitFor({ timeout: 120000 }),
]);
if (await page.locator('#clarifyPanel:not([hidden])').count()) {
  console.log(`反問：${await page.locator('#clarifyQuestion').textContent()}`);
  await page.locator('#clarifyOptions button').first().click();
}
await page.locator('#answerPanel:not([hidden])').waitFor({ timeout: 180000 });
await page.locator('#citations li').first().waitFor({ timeout: 10000 });
console.log(`回答：${(await page.locator('#answer').textContent()).slice(0, 80)}…`);
console.log(`步驟數：${await page.locator('#steps > li').count()}`);
await page.screenshot({ path: `${prefix}.png`, fullPage: true });
console.log(`已截圖：${prefix}.png`);
await browser.close();
