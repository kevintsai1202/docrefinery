/**
 * 投影片與沉浸式長頁（同一份報告 JSON）：打開既有的查詢（不花 LLM 費用）→ 投影片 → 鍵盤翻頁截圖 → 列印版 PDF → 長頁截圖。
 *
 * 用法（PowerShell 7，於 e2e 目錄）：node scripts/slides.mjs <專案 id> <查詢 id>
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）；DOCREFINERY_DARK=1 用深色主題。
 * 產出 ../logs/slides-<主題>-<n>.png、../logs/slides-<主題>.pdf、../logs/slides-<主題>-immersive.png
 */
import { chromium } from '@playwright/test';

const [project, run] = process.argv.slice(2);
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';
const theme = process.env.DOCREFINERY_DARK === '1' ? 'dark' : 'light';
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1600, height: 1000 }, colorScheme: theme });
const errors = [];
page.on('pageerror', (e) => errors.push(e.message));
await page.goto(`${base}/app/ask?project=${project}&run=${run}`);
await page.locator('section[aria-label="結果"]').waitFor({ timeout: 30000 });

// 投影片：標題頁 → 往後按，每次換頁截圖
await page.getByRole('button', { name: '投影片' }).click();
const deck = page.getByRole('dialog', { name: '投影片' });
await deck.waitFor();
const total = Number((await deck.getByLabel('頁碼').innerText()).split('/')[1]);
console.log(`共 ${total} 頁`);
let shot = 0;
let last = '';
for (let i = 0; i < 40; i++) {
  const now = await deck.getByLabel('頁碼').innerText();
  if (now !== last) {
    await page.waitForTimeout(900); // 等換頁動畫與圖表
    await page.screenshot({ path: `../logs/slides-${theme}-${++shot}.png` });
    last = now;
  }
  if (await deck.getByRole('button', { name: '下一頁' }).isDisabled()) break;
  await page.keyboard.press('ArrowRight');
}
console.log(`翻到 ${last.trim()}，截 ${shot} 張`);
if (shot !== total) throw new Error(`頁數不符：${shot} ≠ ${total}`);

// 列印版：按 P 後全部頁展開，用 page.pdf 產出（headless 的 window.print 不會開對話框）
await page.evaluate(() => { window.print = () => {}; });
await page.keyboard.press('p');
await page.locator('.deck-print-page').first().waitFor();
await page.waitForTimeout(1200);
await page.emulateMedia({ media: 'print' });
await page.pdf({ path: `../logs/slides-${theme}.pdf`, width: '16in', height: '9in', printBackground: true });
console.log(`列印版 ${await page.locator('.deck-print-page').count()} 頁`);
await page.emulateMedia({ media: 'screen' });
await page.keyboard.press('Escape');
await page.reload();
await page.locator('section[aria-label="結果"]').waitFor({ timeout: 30000 });

// 沉浸式長頁：捲到第二頁截圖
await page.getByRole('button', { name: '長頁' }).click();
const long = page.getByRole('dialog', { name: '沉浸式長頁' });
await long.waitFor();
await long.getByRole('region', { name: '第 2 頁' }).scrollIntoViewIfNeeded();
await page.waitForTimeout(1200);
await page.screenshot({ path: `../logs/slides-${theme}-immersive.png` });
await page.keyboard.press('Escape');
await deck.waitFor({ state: 'detached' }).catch(() => {});
console.log(errors.length ? `頁面錯誤：${errors.join('｜')}` : '通過：沒有頁面錯誤');
await browser.close();
