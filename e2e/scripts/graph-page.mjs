/**
 * 圖譜頁：開啟 → 等圖畫好 → 點一個指標節點看內容 → 勾選它與一個年度節點 → 查數值 → 截整頁。
 * 以 Cytoscape 的 API 取節點（canvas 上沒有 DOM 元素可點）。
 *
 * 用法（PowerShell 7，於 e2e 目錄；應用需執行中）：
 *   node scripts/graph-page.mjs <projectId> "<指標名稱>" <西元年> ../logs/graph-page
 * 產出：../logs/graph-page.png
 */
import { chromium } from '@playwright/test';

const [projectId, indicator, year, prefix = '../logs/graph-page'] = process.argv.slice(2);
if (!projectId || !indicator || !year) {
  console.error('用法：node scripts/graph-page.mjs <projectId> "<指標>" <西元年> <輸出前綴>');
  process.exit(1);
}
const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1400, height: 1200 } });
page.on('pageerror', (e) => console.log(`頁面錯誤：${e.message}`));
await page.goto(`${base}/projects/graph.html?project=${encodeURIComponent(projectId)}`);
await page.waitForFunction(() => document.getElementById('status').textContent.startsWith('顯示'), null,
  { timeout: 60000 });
console.log(await page.locator('#status').textContent(), '｜', await page.locator('#buildInfo').textContent());

// 透過畫面上的 cytoscape 物件找節點並模擬點選（tap 事件）；不在圖上的先用搜尋加入
async function tap(kind, key) {
  const present = await page.evaluate(([k, v]) => {
    const cy = document.getElementById('cy')._cyreg.cy;
    return cy.nodes().filter((x) => x.data('kind') === k && x.data('key') === v).length > 0;
  }, [kind, key]);
  if (!present) {
    await page.locator('#searchBox').fill(key);
    await page.locator('#searchBtn').click();
    await page.locator('#searchResults a').first().waitFor({ timeout: 20000 });
    await page.locator('#searchResults a', { hasText: key }).first().click();
    await page.waitForFunction((v) => document.getElementById('nodeTitle').textContent.includes(v), key.slice(0, 6),
      { timeout: 30000 });
    await page.locator('#pick').check();
    return;
  }
  const ok = await page.evaluate(([k, v]) => {
    const cyEl = document.getElementById('cy');
    const cy = cyEl && cyEl._cyreg && cyEl._cyreg.cy;
    if (!cy) return false;
    const n = cy.nodes().filter((x) => x.data('kind') === k && x.data('key') === v);
    if (!n.length) return false;
    n[0].emit('tap');
    return true;
  }, [kind, key]);
  if (!ok) throw new Error(`找不到節點 ${kind} ${key}`);
  await page.waitForFunction((v) => document.getElementById('nodeTitle').textContent.includes(v), key.slice(0, 6),
    { timeout: 20000 });
  await page.locator('#pick').check();
}

await tap('INDICATOR', indicator);
console.log(`節點內容：${(await page.locator('#nodeContent').innerText()).replace(/\s+/g, ' ').slice(0, 120)}`);
await tap('PERIOD', year);
console.log(`選取：${await page.locator('#selectionText').textContent()}`);
await page.locator('#factsBtn').click();
await page.waitForFunction(() => /筆$/.test(document.getElementById('status').textContent), null, { timeout: 30000 });
console.log(`查數值：${await page.locator('#status').textContent()}`);
for (const tr of (await page.locator('#factRows tr').all()).slice(0, 3)) {
  console.log('  ' + (await tr.innerText()).replace(/\s+/g, ' ').slice(0, 140));
}
await page.screenshot({ path: `${prefix}.png`, fullPage: true });
console.log(`已截圖：${prefix}.png`);
await browser.close();
