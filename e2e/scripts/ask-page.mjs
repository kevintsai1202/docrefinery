/**
 * 詢問主功能（/app/ask）：首頁轉到詢問 → 沒選專案時只有專案卡片、沒有輸入框 → 點專案 → 出現輸入框與範例問題 →
 * 點範例問題帶入輸入框（不送出，不花 LLM 費用）→ 左側導覽第一項是「詢問」。
 *
 * 用法（PowerShell 7，於 e2e 目錄）：node scripts/ask-page.mjs [專案名稱關鍵字]
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）。產出 ../logs/ask-*.png
 */
import { chromium } from '@playwright/test';

const keyword = process.argv[2] ?? '勞動';
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1400, height: 900 } });
const problems = [];
page.on('pageerror', (e) => problems.push(`頁面錯誤：${e.message}`));
const check = (ok, msg) => (ok ? console.log(`✓ ${msg}`) : problems.push(`✗ ${msg}`));

await page.goto(`${base}/app/`);
await page.waitForURL('**/app/ask');
await page.getByText('先選擇要詢問的專案').waitFor({ timeout: 20000 });
check((await page.getByLabel('問題').count()) === 0, '未選專案時沒有輸入框');
const first = await page.getByRole('navigation', { name: '主要導覽' }).getByRole('link').first().textContent();
check(first.includes('詢問'), `左側導覽第一項是「詢問」（實際：${first.trim()}）`);
await page.screenshot({ path: '../logs/ask-picker.png' });

await page.getByRole('region', { name: '選擇專案' }).getByRole('button', { name: new RegExp(keyword) }).first().click();
await page.waitForURL(/project=/);
await page.getByLabel('問題').waitFor({ timeout: 20000 });
const examples = page.getByLabel('可以這樣問').getByRole('button');
check((await examples.count()) > 0, `有範例問題 ${await examples.count()} 個`);
const q = (await examples.first().textContent()).trim();
await examples.first().click();
check((await page.getByLabel('問題').inputValue()) === q, `點範例問題帶入輸入框：${q}`);
await page.screenshot({ path: '../logs/ask-ready.png' });

console.log(problems.length ? problems.join('\n') : '全部通過，沒有頁面錯誤');
await browser.close();
