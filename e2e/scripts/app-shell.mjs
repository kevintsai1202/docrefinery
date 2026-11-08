/**
 * 新版前端外框（/app/）：開專案頁 → 等專案卡片 → 用左側導覽切到查詢 → 重新整理（深層連結不 404）
 * → 切換主題 → 確認沒有頁面錯誤與 CSP 違規 → 截圖。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中、前端已建置）：
 *   node scripts/app-shell.mjs ../logs/app-shell
 * 產出：../logs/app-shell.png、../logs/app-shell-dark.png
 */
import { chromium } from '@playwright/test';

const [prefix = '../logs/app-shell'] = process.argv.slice(2);
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1300, height: 900 } });
const problems = [];
page.on('pageerror', (e) => problems.push(`頁面錯誤：${e.message}`));
page.on('console', (m) => {
  if (m.type() === 'error') problems.push(`console：${m.text()}`);
});

await page.goto(`${base}/app/`);
await page.waitForURL('**/app/projects');
await page.getByTestId('project-list').locator('li').first().waitFor({ timeout: 30000 });
console.log(`專案卡片：${await page.getByTestId('project-list').locator('li').count()} 張`);
await page.screenshot({ path: `${prefix}.png` });

await page.getByRole('link', { name: '查詢' }).click();
await page.waitForURL('**/app/query');
const res = await page.reload();
console.log(`重新整理 /app/query：HTTP ${res.status()}，標題「${await page.locator('h1').textContent()}」`);

// 主題：跟隨系統 → 淺色 → 深色
await page.getByTitle(/主題/).click();
await page.getByTitle(/主題/).click();
console.log(`深色模式：${await page.evaluate(() => document.documentElement.classList.contains('dark'))}`);
await page.goto(`${base}/app/projects`);
await page.getByTestId('project-list').locator('li').first().waitFor();
await page.screenshot({ path: `${prefix}-dark.png` });

// 缺少的靜態檔仍要 404（不能被當成頁面）
const missing = await page.request.get(`${base}/app/assets/missing-123.js`);
console.log(`缺少的 js：HTTP ${missing.status()}`);

console.log(problems.length ? problems.join('\n') : '沒有頁面錯誤');
console.log(`已截圖：${prefix}.png、${prefix}-dark.png`);
await browser.close();
