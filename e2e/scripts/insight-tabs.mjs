/**
 * 新版圖譜與稽核分頁（/app/projects/:id/graph、/audit）：
 * 左側導覽「圖譜」轉到目前專案的圖譜分頁 → 等 3D 畫布 → 點專案議題 → 點畫布中央附近找節點 → 搜尋節點並點結果 → 右側出現節點內容
 * → 若是地區／指標／年度就勾選並查數值 → 切到「稽核」分頁 → 切換狀態篩選（全部）→ 展開第一筆細項 → 確認沒有頁面錯誤 → 截圖。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中、前端已建置，專案需已有資料）：
 *   node scripts/insight-tabs.mjs ../logs/insight [搜尋字] [專案 id]
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）。
 * 產出：../logs/insight-graph.png、-graph-node.png、-audit.png
 */
import { chromium } from '@playwright/test';

const [prefix = '../logs/insight', keyword = '所得'] = process.argv.slice(2);
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1400, height: 900 } });
const problems = [];
page.on('pageerror', (e) => problems.push(`頁面錯誤：${e.message}`));
page.on('console', (m) => {
  if (m.type() === 'error') problems.push(`console：${m.text()}`);
});

// 左側導覽的「圖譜」→ 目前專案的圖譜分頁；指定專案時（第三個參數）先用舊網址 /app/graph?project= 記住該專案
const project = process.argv[4];
if (project) {
  await page.goto(`${base}/app/graph?project=${encodeURIComponent(project)}`);
  await page.waitForURL(/\/app\/projects\/[^/]+\/graph/);
  await page.getByTestId('graph-canvas').waitFor();
  await page.waitForTimeout(500); // 工作區記住專案
  await page.goto(`${base}/app/projects`);
} else {
  await page.goto(`${base}/app/projects`);
}
await page.getByRole('navigation', { name: '主要導覽' }).getByRole('link', { name: '圖譜' }).click();
await page.waitForURL(/\/app\/projects\/[^/]+\/graph/);
console.log(`圖譜分頁：${new URL(page.url()).pathname}`);
const canvas = page.getByTestId('graph-canvas');
// 等 3D 畫布或空狀態
await page.waitForFunction(() => {
  const box = document.querySelector('[data-testid="graph-canvas"]');
  return Boolean(box && (box.querySelector('canvas') || box.textContent.includes('圖譜還沒有節點')));
}, null, { timeout: 30000 });
await page.waitForTimeout(2500); // 進場動畫
console.log(`建圖資訊：${await page.getByRole('group', { name: '節點種類' }).locator('span').last().textContent()}`);
await page.screenshot({ path: `${prefix}-graph.png` });

// 議題聚焦：點議題 → 右側列子項（可只看一類）；種類的「只看」按鈕；全程不重新抓圖譜（不重新排版散開）
const topicChips = page.getByRole('group', { name: '專案議題' }).getByRole('button');
const countText = async () => (await page.getByTestId('graph-canvas').locator('p').last().textContent()).split('・')[0];
if (await topicChips.count()) {
  let graphFetches = 0;
  page.on('request', (req) => { if (/\/graph\?/.test(req.url())) graphFetches++; });
  const name = (await topicChips.first().textContent()).trim();
  await topicChips.first().click();
  const aside = page.getByRole('complementary', { name: '節點內容' });
  await aside.locator('h3', { hasText: name }).waitFor({ timeout: 15000 });
  const kindsInPanel = await aside.getByRole('group', { name: '子項種類' }).getByRole('button').allTextContents();
  console.log(`聚焦議題「${name}」：${await aside.locator('p').first().textContent()}；子項種類 ${kindsInPanel.join('、')}`);
  await page.waitForTimeout(1200);
  await page.screenshot({ path: `${prefix}-graph-topic.png` });
  const before = await countText();
  await page.getByRole('button', { name: '只看指標' }).click();
  await page.waitForTimeout(800);
  const solo = await countText();
  await page.getByRole('button', { name: '顯示全部' }).click();
  await page.waitForTimeout(800);
  console.log(`只看指標：${before} → ${solo} → 還原 ${await countText()}；期間重新抓圖譜 ${graphFetches} 次`);
  await topicChips.first().click();
}

// 搜尋節點 → 點第一個結果 → 右側節點內容
await page.getByLabel('搜尋節點').fill(keyword);
await page.getByRole('button', { name: '搜尋', exact: true }).click();
const results = page.getByRole('list', { name: '搜尋結果' });
await results.waitFor({ timeout: 15000 });
const result = results.getByRole('button').first();
if (await result.count()) {
  console.log(`搜尋「${keyword}」第一筆：${await result.textContent()}`);
  await result.click();
  const aside = page.getByRole('complementary', { name: '節點內容' });
  await aside.locator('h3').waitFor();
  console.log(`節點：${await aside.locator('h3').textContent()}；相連 ${await aside.locator('ul').last().locator('li').count()} 個`);
  // 地區／指標／年度可勾選查數值
  const pick = aside.getByLabel('加入查數值的選取');
  if (await pick.count()) {
    await pick.check();
    await page.getByRole('button', { name: '查數值', exact: true }).click();
    await page.waitForTimeout(1500);
    console.log(`查數值：${await page.locator('section').last().locator('tbody tr').count()} 筆`);
  }
  await page.waitForTimeout(1200);
  await page.screenshot({ path: `${prefix}-graph-node.png` });
} else {
  console.log(`搜尋「${keyword}」沒有結果`);
}

// 稽核分頁
await page.getByRole('navigation', { name: '專案分頁' }).getByRole('link', { name: '稽核' }).click();
await page.waitForURL(/\/audit/);
await page.getByRole('heading', { name: '表內加總一致性' }).waitFor();
await page.getByRole('group', { name: '狀態篩選' }).getByRole('button', { name: '全部' }).click();
await page.waitForTimeout(1500);
const rows = page.locator('table').first().locator('tbody tr');
console.log(`稽核（全部）：${await rows.count()} 筆；摘要「${await page.getByRole('group', { name: '狀態篩選' }).locator('xpath=following-sibling::span').textContent().catch(() => '')}」`);
const expand = rows.first().getByRole('button', { name: /項）/ });
if (await expand.count()) await expand.click();
await page.screenshot({ path: `${prefix}-audit.png` });

if (problems.length) {
  console.log(`發現問題：\n${problems.join('\n')}`);
  process.exitCode = 1;
} else {
  console.log('沒有頁面錯誤');
}
await browser.close();
