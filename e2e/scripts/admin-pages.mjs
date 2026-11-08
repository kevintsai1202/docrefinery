/**
 * 新版管理介面（專案工作區 /app/projects/:id/...）：
 * 1. 文件分頁：選第一份文件 → 點「切塊與向量索引」→ 展開切塊 → 點一塊開側邊內容 → 截圖。
 * 2. 文件的「向量」按鈕：進向量空間並聚焦該文件（右上角「只看」）→ 截圖。
 * 3. 向量空間：用搜尋選一個切塊 → 右側顯示切塊內容與近鄰清單 → 截圖。
 * 4. 設定：切到「檢索與查詢」→ 雙擊一個數字設定改值 Enter → 出現「已儲存」→ 按復原 → 還原；
 *    檢索策略的表單：改 precise 的「重排後保留幾塊」→ 已儲存 → 截圖 → 還原檢索策略。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中）：
 *   node scripts/admin-pages.mjs <projectId> ../logs/admin
 * 產出：../logs/admin-documents.png、-chunk、-doc-vectors、-vectors、-settings、-strategies.png
 */
import { chromium } from '@playwright/test';

const [projectId, prefix = '../logs/admin'] = process.argv.slice(2);
if (!projectId) {
  console.error('用法：node scripts/admin-pages.mjs <projectId> <輸出前綴>');
  process.exit(1);
}
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';
const browser = await chromium.launch({ args: ['--use-gl=swiftshader', '--enable-webgl', '--ignore-gpu-blocklist'] });
const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
const problems = [];
page.on('pageerror', (e) => problems.push(`頁面錯誤：${e.message}`));
page.on('console', (m) => m.type() === 'error' && problems.push(`console：${m.text()}`));

// ---------- 1. 上傳與進度 ----------
const ws = `${base}/app/projects/${encodeURIComponent(projectId)}`;
await page.goto(`${ws}/documents`);
const list = page.getByLabel('文件清單');
await list.locator('button').first().waitFor({ timeout: 30000 });
console.log(`文件：${await list.locator('button').count()} 份`);
// 選切塊最多的那份（看得到分組）
await list.locator('button').first().click();
await page.getByLabel('處理流程').waitFor();
await page.getByLabel('處理流程').getByText('切塊與向量索引').click();
await page.getByRole('toolbar', { name: '依種類篩選' }).waitFor({ timeout: 20000 });
console.log(`切塊篩選：${(await page.getByRole('toolbar', { name: '依種類篩選' }).innerText()).replace(/\s+/g, ' ')}`);
await page.screenshot({ path: `${prefix}-documents.png` });
const firstChunk = page.getByLabel('處理明細').locator('ul.divide-y button').first();
await firstChunk.click();
await page.getByRole('dialog').waitFor();
console.log(`切塊內容：${(await page.getByRole('dialog').innerText()).replace(/\s+/g, ' ').slice(0, 120)}，表格格子 ${await page.getByRole('dialog').locator('table').count()} 個`);
await page.screenshot({ path: `${prefix}-chunk.png` });
await page.keyboard.press('Escape');

// ---------- 2. 文件的向量 ----------
await page.getByTitle('在向量空間看這份文件的切塊').click();
await page.waitForURL(/\/vectors\?doc=/);
await page.locator('canvas').waitFor({ timeout: 30000 });
await page.getByText(/^只看：/).waitFor({ timeout: 30000 });
console.log(`聚焦文件：${await page.getByText(/^只看：/).innerText()}`);
await page.waitForTimeout(2500);
await page.screenshot({ path: `${prefix}-doc-vectors.png` });

// ---------- 3. 向量空間 ----------
await page.goto(`${ws}/vectors`);
await page.locator('canvas').waitFor({ timeout: 30000 });
await page.waitForTimeout(3000);
// 直接點畫面上的球（掃描格點直到選到一個）：驗證點擊判定
const box = await page.locator('canvas').boundingBox();
let clicked = false;
for (let gy = 0.3; gy <= 0.7 && !clicked; gy += 0.04) {
  for (let gx = 0.3; gx <= 0.7 && !clicked; gx += 0.04) {
    await page.mouse.click(box.x + box.width * gx, box.y + box.height * gy);
    clicked = await page.getByRole('button', { name: '取消選取' }).isVisible().catch(() => false);
  }
}
console.log(`點擊球體：${clicked ? '選到切塊' : '沒有選到任何切塊'}`);
await page.goto(`${ws}/vectors`);
await page.locator('canvas').waitFor({ timeout: 30000 });
await page.waitForTimeout(2500);
await page.getByLabel('搜尋切塊').fill('就業');
const hit = page.locator('ul button').filter({ hasText: /p\.\d+/ }).first();
if (await hit.count()) {
  await hit.click();
  await page.getByLabel('切塊內容').waitFor();
  await page.waitForTimeout(1500);
  const panel = await page.locator('aside').last().boundingBox();
  console.log(`面板寬度：${Math.round(panel.width)}px`);
  console.log(`切塊內容：${(await page.getByLabel('切塊內容').innerText()).replace(/\s+/g, ' ').slice(0, 80)}，表格格子 ${await page.getByLabel('切塊內容').locator('table').count()} 個`);
  await page.screenshot({ path: `${prefix}-vectors.png` });
  // 放大鏡：彈出視窗顯示同一份內容
  await page.getByRole('button', { name: '放大檢視' }).click();
  await page.getByRole('dialog').waitFor();
  await page.waitForTimeout(1000);
  console.log(`放大檢視：表格格子 ${await page.getByRole('dialog').locator('table').count()} 個`);
  await page.screenshot({ path: `${prefix}-vectors-zoom.png` });
  await page.keyboard.press('Escape');
  // 最相近分頁
  await page.getByRole('tab', { name: /最相近/ }).click();
  await page.getByLabel('最相近的切塊').locator('li').first().waitFor();
  const sims = await page.locator('aside li button span.tabular-nums').allInnerTexts();
  console.log(`近鄰：${sims.length} 個，相似度 ${sims.slice(0, 5).join('、')}`);
  // 拖曳把手加寬
  const handle = page.getByRole('separator', { name: '拖曳調整面板寬度' });
  const hb = await handle.boundingBox();
  await page.mouse.move(hb.x + 2, hb.y + 50);
  await page.mouse.down();
  await page.mouse.move(hb.x - 150, hb.y + 50, { steps: 5 });
  await page.mouse.up();
  console.log(`拖曳後面板寬度：${Math.round((await page.locator('aside').last().boundingBox()).width)}px`);
} else {
  console.log('搜尋沒有結果');
}

// 從表格連過來的點要特別標示
const linkedChunk = new URL(page.url()).searchParams.get('chunk');
if (linkedChunk) {
  await page.goto(`${ws}/vectors?chunk=${linkedChunk}&from=TABLE`);
  await page.getByText(/從表格連過來/).first().waitFor({ timeout: 30000 });
  await page.waitForTimeout(2000);
  console.log('連結標示：從表格連過來');
  await page.screenshot({ path: `${prefix}-linked.png` });
}

// ---------- 4. 設定 ----------
await page.goto(`${base}/app/settings`);
await page.getByRole('button', { name: '檢索與查詢' }).click();
const editable = page.getByTitle('雙擊編輯').first();
await editable.waitFor();
await editable.dblclick();
const input = page.locator('input[type="number"]:focus');
// 顯示文字含範圍提示，改從編輯框讀目前值
const before = await input.inputValue();
const next = String(Number(before) + 1);
await input.fill(next);
await input.press('Enter');
await page.getByRole('status').filter({ hasText: '已儲存' }).waitFor({ timeout: 10000 });
console.log(`設定：${before} → ${next}，${await page.getByRole('status').filter({ hasText: '已儲存' }).innerText()}`);
await page.screenshot({ path: `${prefix}-settings.png` });
await page.getByRole('button', { name: '復原' }).click();
await page.waitForTimeout(1500);
console.log(`復原後：${await page.getByTitle('雙擊編輯').first().innerText()}`);
// 復原是把舊值再存一次（會變成「已調整」）；最後按還原回到預設，不在設定留下測試痕跡
const label = await page.getByLabel(/^還原 /).first().getAttribute('aria-label');
await page.getByLabel(/^還原 /).first().click();
await page.waitForTimeout(1000);
console.log(`已${label}，剩餘調整過的設定：${await page.getByLabel(/^還原 /).count()} 項`);

// 檢索策略的表單
const keep = page.getByLabel('precise 重排後保留幾塊');
await keep.waitFor();
const keepBefore = await keep.inputValue();
await keep.fill(String(Number(keepBefore || 15) + 5));
await keep.press('Enter');
await page.getByRole('status').filter({ hasText: '已儲存' }).waitFor({ timeout: 10000 });
console.log(`策略表單：precise 重排後保留 ${keepBefore} → ${await page.getByLabel('precise 重排後保留幾塊').inputValue()}`);
console.log(`問題類型對應：${(await page.getByLabel('單一事實 使用的策略').innerText()).trim()}`);
await page.screenshot({ path: `${prefix}-strategies.png` });
await page.getByLabel('還原 檢索策略').click();
await page.waitForTimeout(1000);
console.log(`還原後剩餘調整過的設定：${await page.getByLabel(/^還原 /).count()} 項`);

console.log(problems.length ? problems.join('\n') : '沒有頁面錯誤');
await browser.close();
