/**
 * 檢視工具逐頁截圖：開啟文件，點目錄的「第 N 頁」，把該頁捲到最上方後截圖。
 * 用途：人工檢查特定頁（例如專利的圖式頁、說明書頁）解析成 Markdown 後的呈現。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中）：
 *   node scripts/viewer-pages.mjs <documentId> 3,5 ../logs/patent
 * 產出：../logs/patent-p3.png、../logs/patent-p5.png
 */
import { chromium } from '@playwright/test';

const [docId, pagesArg = '1', prefix = '../logs/viewer'] = process.argv.slice(2);
if (!docId) {
  console.error('用法：node scripts/viewer-pages.mjs <documentId> <頁碼,逗號分隔> <輸出前綴>');
  process.exit(1);
}
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1400, height: 1000 } });
await page.goto(`${base}/viewer/index.html?doc=${encodeURIComponent(docId)}`);
// 等檢視工具載入完成（目錄出現第 1 頁）
await page.getByText('第 1 頁', { exact: true }).first().waitFor();
for (const n of pagesArg.split(',').map((s) => s.trim()).filter(Boolean)) {
  await page.getByText(`第 ${n} 頁`, { exact: true }).first().click();
  await page.waitForTimeout(800);
  const out = `${prefix}-p${n}.png`;
  await page.screenshot({ path: out });
  console.log(`已截圖：${out}`);
}
await browser.close();
