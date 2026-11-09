/**
 * 檢視器從網址直接開文件（/viewer/index.html?doc=<id>，例如新版介面「開原檔」）時，要自動選取所屬專案，
 * 「檔案清單」「附件清單」的數字不能是 0（2026-11-10 使用者回報的問題）。
 *
 * 用法（PowerShell 7，於 e2e 目錄）：node scripts/viewer-project-sync.mjs <專案 id>
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）。
 */
import { chromium } from '@playwright/test';

const [project] = process.argv.slice(2);
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';
const docs = await (await fetch(`${base}/api/v1/projects/${project}/documents`)).json();
const doc = docs.find((d) => d.parsedDocumentId) ?? docs[0];
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1400, height: 900 } });
await page.goto(`${base}/viewer/index.html?doc=${doc.documentId}`);
await page.waitForFunction(() => Number(document.getElementById('filesCountBadge')?.textContent) > 0, null, { timeout: 20000 }).catch(() => {});
const files = await page.locator('#filesCountBadge').textContent();
const atts = await page.locator('#attachmentsCountBadge').textContent();
console.log(`檔案清單 ${files}、附件清單 ${atts}`);
console.log(Number(files) > 0 ? '通過：已選取所屬專案' : '失敗：數字仍是 0');
await page.screenshot({ path: '../logs/viewer-sync.png' });
await browser.close();
