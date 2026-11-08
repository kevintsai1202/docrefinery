/**
 * 處理進度頁截圖：開啟專案的 progress 頁，等表格載入後點第一份文件看詳細時間軸（SSE）；
 * 加 --redigest 時按「重新摘要含待審的文件」建立批次任務，等批次區塊出現後點開明細，截整頁。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中）：
 *   node scripts/progress-page.mjs <projectId> ../logs/progress [--redigest]
 * 產出：../logs/progress.png
 */
import { chromium } from '@playwright/test';

const args = process.argv.slice(2).filter((a) => a !== '--redigest');
const redigest = process.argv.includes('--redigest');
const [projectId, prefix = '../logs/progress'] = args;
if (!projectId) {
  console.error('用法：node scripts/progress-page.mjs <projectId> <輸出前綴>');
  process.exit(1);
}
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1400, height: 1000 } });
await page.goto(`${base}/projects/progress.html?project=${encodeURIComponent(projectId)}`);
await page.locator('a.doc').first().waitFor();
await page.locator('a.doc').first().click();
await page.locator('#detailStages li').first().waitFor();
if (redigest) {
  // 建立批次任務（結果快取開啟時，內容沒變的章節直接沿用，不重新呼叫 LLM）
  await page.locator('#redigestReview').click();
  await page.locator('#status').filter({ hasText: '已排入' }).waitFor();
}
// 批次區塊：有批次就點開第一筆看明細
const batch = page.locator('.batch').first();
if (await batch.count() || redigest) {
  await batch.waitFor({ timeout: 15000 });
  await batch.click();
  await page.locator('#batchDetail table tbody tr').first().waitFor();
  console.log(`批次：${(await batch.locator('div').first().textContent()).trim()}`);
}
await page.screenshot({ path: `${prefix}.png`, fullPage: true });
console.log(`已截圖：${prefix}.png`);
await browser.close();
