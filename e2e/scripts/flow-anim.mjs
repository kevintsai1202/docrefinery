/**
 * 橫向關卡動畫（查詢的 RAG 過程、文件處理過程）：
 * 查詢分頁 → 點「最近的查詢」第一筆 → 等結果 → 按「重播過程」→ 每隔一段時間截圖，記錄當下執行中的關卡；
 * 再逐一點關卡確認既有腳本的選擇器仍可用；
 * 文件分頁 → 點第一份文件 → 按「重播處理過程」→ 同樣截圖。只讀取既有紀錄，不送出新查詢、不上傳。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中）：
 *   node scripts/flow-anim.mjs ../logs/flow <專案 id>
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）；DOCREFINERY_DARK=1 用深色主題（跟隨系統）。
 * 也檢查：處理完的紀錄打開時與重播結束後，動畫收成完成列（role=status）。
 * 產出：../logs/flow-query-<n>.png、-doc-<n>.png
 */
import { chromium } from '@playwright/test';

const [prefix = '../logs/flow', project] = process.argv.slice(2);
if (!project) throw new Error('請給專案 id');
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1600, height: 1000 }, colorScheme: process.env.DOCREFINERY_DARK === '1' ? 'dark' : 'light' });
const problems = [];
page.on('pageerror', (e) => problems.push(`頁面錯誤：${e.message}`));

/** 目前執行中的關卡名稱（li data-state=running）。 */
const runningLane = () =>
  page.locator('[aria-label="處理流程"] li[data-state="running"] button span.truncate').first().textContent({ timeout: 500 }).catch(() => '（無）');

/** 重播並依序截圖，直到重播按鈕回到「重播」字樣。 */
async function capture(button, tag) {
  const heights = [];
  await button.click();
  for (let i = 1; i <= 12; i++) {
    await page.waitForTimeout(i === 1 ? 1800 : 3000);
    const lane = await runningLane();
    // 動畫層固定高度：重播期間每格記錄流程區塊高度（結束後會收成完成列，高度本來就會變，不列入）
    if (await page.getByRole('button', { name: /停止重播/ }).count()) {
      heights.push(Math.round((await page.getByLabel('處理流程').locator('..').boundingBox()).height));
    }
    await page.screenshot({ path: `${prefix}-${tag}-${i}.png` });
    console.log(`${tag} #${i}：執行中＝${lane}`);
    if (!(await page.getByRole('button', { name: /停止重播/ }).count())) break;
  }
  if (new Set(heights).size > 1) problems.push(`${tag} 動畫層高度不固定：${heights.join(',')}`);
  else console.log(`${tag} 動畫層高度固定 ${heights[0]}px`);
  // 重播結束：應收成完成列
  await page.waitForTimeout(1200);
  const done = await page.getByRole('status').filter({ hasText: /完成/ }).count();
  if (!done) problems.push(`${tag} 重播結束後沒有收成完成列`);
  else console.log(`${tag} 重播結束已收成完成列：${(await page.getByRole('status').filter({ hasText: /完成/ }).first().textContent()).trim()}`);
  await page.screenshot({ path: `${prefix}-${tag}-done.png` });
}

// 查詢：最近的查詢第一筆 → 重播
await page.goto(`${base}/app/projects/${project}/query`);
await page.getByRole('complementary', { name: '最近的查詢' }).getByRole('button').first().click();
await page.getByRole('button', { name: '重播過程' }).waitFor({ timeout: 20000 });
await capture(page.getByRole('button', { name: '重播過程' }), 'query');

// 既有腳本（demo/02-tour、query-page）依賴的選擇器：按關卡名稱點按鈕、li data-state
for (const label of ['理解問題', '檢索區塊', '擴展來源', '關聯資料', '圖文報告']) {
  await page.getByRole('button', { name: new RegExp(label) }).first().click();
  const cur = await page.locator('[aria-label="處理流程"] [aria-current="step"] span[title]').first().getAttribute('title');
  if (cur !== label) problems.push(`點「${label}」後選到「${cur}」`);
}
await page.getByRole('button', { name: /檢索區塊/ }).first().click();
await page.waitForTimeout(2500);
await page.screenshot({ path: `${prefix}-query-funnel.png` });

// 文件：第一份 → 重播
await page.goto(`${base}/app/projects/${project}/documents`);
await page.locator('main button:has(svg.lucide-file-text)').first().click();
await page.getByRole('button', { name: '重播處理過程' }).waitFor({ timeout: 20000 });
await capture(page.getByRole('button', { name: '重播處理過程' }), 'doc');
// admin-pages 依賴的選擇器：在處理流程裡點「切塊與向量索引」
await page.getByLabel('處理流程').getByText('切塊與向量索引').click();
await page.getByRole('toolbar', { name: '依種類篩選' }).waitFor({ timeout: 20000 });

console.log(problems.length ? problems.join('\n') : '沒有頁面錯誤');
await browser.close();
