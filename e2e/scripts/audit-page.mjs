/**
 * 稽核頁：開啟待覆核清單 → 印出摘要與前幾列 → 展開第一筆的細項 → 第一筆按「排除」→ 確認從待覆核消失
 * → 切到「人工排除」再按「改回待覆核」還原 → 截整頁。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中、專案已稽核過）：
 *   node scripts/audit-page.mjs <projectId> ../logs/audit-page
 * 產出：../logs/audit-page.png
 */
import { chromium } from '@playwright/test';

const [projectId, prefix = '../logs/audit-page'] = process.argv.slice(2);
if (!projectId) {
  console.error('用法：node scripts/audit-page.mjs <projectId> <輸出前綴>');
  process.exit(1);
}
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1300, height: 1000 } });
page.on('pageerror', (e) => console.log(`頁面錯誤：${e.message}`));
await page.goto(`${base}/projects/audit.html?project=${encodeURIComponent(projectId)}`);
await page.locator('#rows tr').first().waitFor({ timeout: 30000 });
console.log(await page.locator('#summary').textContent());
for (const tr of (await page.locator('#rows tr').all()).slice(0, 4)) {
  console.log((await tr.innerText()).replace(/\s+/g, ' ').slice(0, 160));
}
await page.locator('#rows details summary').first().click();
console.log(`細項：${(await page.locator('#rows details ul').first().innerText()).replace(/\s+/g, ' ').slice(0, 160)}`);

// 第一筆排除 → 從待覆核消失
const before = await page.locator('#rows tr').count();
const firstTitle = await page.locator('#rows tr').first().innerText();
await page.locator('#rows tr').first().getByRole('button', { name: '排除' }).click();
await page.waitForFunction((n) => document.querySelectorAll('#rows tr').length === n - 1, before);
console.log(`排除後待覆核 ${before} → ${await page.locator('#rows tr').count()}`);

// 還原：人工排除 → 改回待覆核
await page.selectOption('#statusFilter', 'DISMISSED');
await page.locator('#rows tr').first().waitFor();
const dismissed = await page.locator('#rows tr').first().innerText();
console.log(`人工排除清單第一筆與剛才相同：${dismissed.split('\n')[0] === firstTitle.split('\n')[0]}`);
await page.locator('#rows tr').first().getByRole('button', { name: '改回待覆核' }).click();
await page.waitForFunction(() => document.querySelectorAll('#rows tr').length === 0);
await page.selectOption('#statusFilter', 'OPEN');
await page.waitForFunction((n) => document.querySelectorAll('#rows tr').length === n, before);
console.log(`還原後待覆核 ${await page.locator('#rows tr').count()}`);

console.log(`跨表差異列數：${await page.locator('#cross tr').count()}`);
await page.screenshot({ path: `${prefix}.png`, fullPage: false });
console.log(`已截圖：${prefix}.png`);
await browser.close();
