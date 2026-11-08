/**
 * 待審表格頁：開啟清單 → 等表格列出現 → 印出前幾列（分數、文件、原因）→ 截整頁。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中）：
 *   node scripts/review-page.mjs <projectId> ../logs/review-page
 * 產出：../logs/review-page.png
 */
import { chromium } from '@playwright/test';

const [projectId, prefix = '../logs/review-page'] = process.argv.slice(2);
if (!projectId) {
  console.error('用法：node scripts/review-page.mjs <projectId> <輸出前綴>');
  process.exit(1);
}
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1300, height: 1000 } });
page.on('pageerror', (e) => console.log(`頁面錯誤：${e.message}`));
await page.goto(`${base}/projects/review.html?project=${encodeURIComponent(projectId)}`);
await page.locator('#rows tr').first().waitFor({ timeout: 30000 });
console.log(await page.locator('#summary').textContent());
for (const tr of (await page.locator('#rows tr').all()).slice(0, 5)) {
  console.log((await tr.innerText()).replace(/\s+/g, ' ').slice(0, 140));
}
// 「開啟」連到檢視器的文件
console.log(`連結：${await page.locator('#rows tr a').first().getAttribute('href')}`);
await page.screenshot({ path: `${prefix}.png`, fullPage: true });
console.log(`已截圖：${prefix}.png`);
await browser.close();
