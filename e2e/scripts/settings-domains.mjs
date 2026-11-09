/**
 * 設定頁：領域（新增 → 出現在建立專案的領域清單 → 刪除）與表格規則表單（不再是 JSON 文字框）。
 * 測試用的領域名稱帶時間戳，結束時刪除；不改表格規則（只確認表單出現）。
 *
 * 用法（PowerShell 7，於 e2e 目錄）：node scripts/settings-domains.mjs
 * 位址可用環境變數 DOCREFINERY_URL 覆寫（預設 http://localhost:8090）。產出 ../logs/settings-domains.png、../logs/settings-table-rules.png
 */
import { chromium } from '@playwright/test';

const base = process.env.DOCREFINERY_URL ?? 'http://localhost:8090';
const name = `e2e 測試領域 ${Date.now()}`;
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1500, height: 1000 } });
page.on('dialog', (d) => d.accept()); // 刪除確認
await page.goto(`${base}/app/settings`);

// 領域：複製內建 → 改名 → 儲存
await page.getByRole('button', { name: '領域' }).click();
const panel = page.getByRole('region', { name: '領域' });
await panel.getByLabel('複製 政府統計報告').click();
const dialog = page.getByRole('dialog');
await dialog.getByPlaceholder('例如：醫院年報').fill(name);
await dialog.getByRole('button', { name: '儲存' }).click();
await panel.getByText(name).waitFor();
console.log('通過：新增自訂領域');
await page.screenshot({ path: '../logs/settings-domains.png' });

// 建立專案的領域清單看得到
const domains = await (await fetch(`${base}/api/v1/domains`)).json();
const mine = domains.find((d) => d.name === name);
console.log(mine && !mine.builtin && mine.baseDomain === 'gov-statistics' ? '通過：API 有新領域、表格範本沿用政府統計報告' : `失敗：${JSON.stringify(mine)}`);

// 表格規則表單（新領域也立即有一組）
await page.getByRole('button', { name: '表格與稽核' }).click();
await page.getByRole('region', { name: '表格類型 特性別交叉表' }).first().waitFor();
const ruleKeys = await page.getByText(/表格規則：/).allInnerTexts();
console.log(`表格規則：${ruleKeys.join('、')}`);
console.log(ruleKeys.some((t) => t.includes(name)) ? '通過：新領域已有表格規則' : '失敗：新領域沒有表格規則');
await page.getByText('表格規則：政府統計報告').scrollIntoViewIfNeeded();
await page.screenshot({ path: '../logs/settings-table-rules.png' });

// 清掉測試領域
await page.getByRole('button', { name: '領域' }).click();
await panel.getByLabel(`刪除 ${name}`).click();
await panel.getByText(name).waitFor({ state: 'detached' });
console.log('通過：刪除測試領域');
await browser.close();
