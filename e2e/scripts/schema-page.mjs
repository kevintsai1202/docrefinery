/**
 * 表格種類與維度編輯頁截圖：開啟專案的 schema 頁，展開第一個維度（縣市）後截圖整頁。
 * 用途：人工確認範本複製結果與編輯畫面。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中）：
 *   node scripts/schema-page.mjs <projectId> ../logs/schema
 * 產出：../logs/schema.png
 */
import { chromium } from '@playwright/test';

const [projectId, prefix = '../logs/schema'] = process.argv.slice(2);
if (!projectId) {
  console.error('用法：node scripts/schema-page.mjs <projectId> <輸出前綴>');
  process.exit(1);
}
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1400, height: 1000 } });
await page.goto(`${base}/projects/schema.html?project=${encodeURIComponent(projectId)}`);
// 等表格種類載入（狀態列顯示數量）
await page.getByText(/表格種類 \d+ 個/).waitFor();
// 展開縣市維度
await page.locator('details.dimension summary').first().click();
await page.screenshot({ path: `${prefix}.png`, fullPage: true });
console.log(`已截圖：${prefix}.png`);
await browser.close();
