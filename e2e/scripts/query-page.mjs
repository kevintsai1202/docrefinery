/**
 * 新版查詢頁（/app/projects/:id/query）：選專案 → 輸入問題送出 → 流水線動畫期間每隔幾秒截圖 → 若反問就選第一個選項繼續
 * → 等結果（圖文報告或文字）→ 點一個引用開側邊明細 → 截圖。印出各階段狀態與報告元件數。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中、有 LLM 金鑰）：
 *   node scripts/query-page.mjs <projectId> "<問題>" ../logs/query-page
 *   node scripts/query-page.mjs <projectId> --run=<runId> ../logs/query-page   # 只開既有的查詢紀錄（不呼叫 LLM）
 * 產出：../logs/query-page-flow-*.png、../logs/query-page-result.png、../logs/query-page-drawer.png
 */
import { chromium } from '@playwright/test';

const [projectId, question = '比較臺北市與高雄市家庭雇主有輪替照顧的情形', prefix = '../logs/query-page'] = process.argv.slice(2);
if (!projectId) {
  console.error('用法：node scripts/query-page.mjs <projectId> "<問題>" <輸出前綴>');
  process.exit(1);
}
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
const problems = [];
page.on('pageerror', (e) => problems.push(`頁面錯誤：${e.message}`));
page.on('console', (m) => m.type() === 'error' && problems.push(`console：${m.text()}`));

if (question.startsWith('--run=')) {
  await page.goto(`${base}/app/projects/${encodeURIComponent(projectId)}/query?run=${question.slice(6)}`);
} else {
  await page.goto(`${base}/app/projects/${encodeURIComponent(projectId)}/query`);
  await page.getByLabel('問題').fill(question);
  await page.getByRole('button', { name: '查詢' }).click();
  await page.waitForURL(/run=/);
}

/** 各階段狀態（data-state）。 */
const states = () => page.locator('[aria-label="處理流程"] li').evaluateAll((lis) => lis.map((li) => `${li.textContent?.slice(0, 4)}:${li.dataset.state}`).join(' '));

let shot = 0;
const deadline = Date.now() + 240_000;
let clarified = false;
while (Date.now() < deadline) {
  if (await page.getByLabel('結果').count()) break;
  if (!clarified && (await page.getByLabel('需要補充條件').count())) {
    console.log('反問：', await page.getByLabel('需要補充條件').locator('h2').textContent());
    await page.screenshot({ path: `${prefix}-clarify.png` });
    await page.getByRole('radio').first().click();
    await page.getByRole('button', { name: '繼續查詢' }).click();
    clarified = true;
    await page.waitForTimeout(1500);
    continue;
  }
  if (shot < 4) {
    await page.screenshot({ path: `${prefix}-flow-${shot}.png` });
    console.log(`流程 ${shot}：${await states()}`);
    shot++;
  }
  await page.waitForTimeout(3000);
}
console.log(`最後：${await states()}`);
const result = page.getByLabel('結果');
if (!(await result.count())) {
  console.log('逾時沒有結果');
} else {
  await result.scrollIntoViewIfNeeded();
  await page.waitForTimeout(1500);
  console.log(`報告：標題「${(await result.locator('article h2').first().textContent().catch(() => '（文字回答）'))}」、`
    + `圖表 ${await result.locator('canvas').count()} 張、表格 ${await result.locator('table').count()} 個、圖片 ${await result.locator('figure img').count()} 張`);
  console.log(`關聯資料：${(await page.getByLabel('關聯資料').innerText().catch(() => '')).replace(/\s+/g, ' ').slice(0, 200)}`);
  await page.screenshot({ path: `${prefix}-result.png`, fullPage: true });
  const cite = result.getByRole('button', { name: /來源 \d+/ }).first();
  if (await cite.count()) {
    await cite.click();
    await page.getByRole('dialog').waitFor();
    console.log(`側邊明細：${(await page.getByRole('dialog').innerText()).replace(/\s+/g, ' ').slice(0, 160)}`);
    // 點引用先看到內容（切塊內文、表格或圖片），最後才是開啟原檔
    const content = page.getByRole('dialog').getByLabel('來源內容');
    await content.locator('p, table, img').first().waitFor({ timeout: 10000 }).catch(() => {});
    console.log(`來源內容：表格 ${await content.locator('table').count()}、圖片 ${await content.locator('img').count()}、文字 ${(await content.locator('p').first().innerText().catch(() => '')).slice(0, 40)}`);
    await page.screenshot({ path: `${prefix}-drawer.png` });
  }
}
console.log(problems.length ? problems.join('\n') : '沒有頁面錯誤');
await browser.close();
