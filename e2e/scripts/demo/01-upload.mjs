/**
 * 影片素材 01：建立專案並上傳報告。
 * 專案列表 → 新增專案（名稱、領域「政府統計報告」、帶入的預設議題）→ 進入工作區 → 看議題對話框 → 一次上傳多份勞動統計報告 → 看各文件的處理進度條與流水線。
 * 上傳後伺服器在背景解析（CPU 版 docling，每頁約 30 秒），本腳本錄到開始處理即結束；處理完成後再跑 02-tour.mjs。
 *
 * 用法（PowerShell 7，於 e2e 目錄）：
 *   node scripts/demo/01-upload.mjs "勞動統計示範" ../samples/raw/gov/a.pdf ../samples/raw/gov/b.pdf ...
 * 產出：../logs/demo/01-upload.webm、01-upload-*.png；最後印出專案 id。
 */
import path from 'node:path';
import { base, session } from './lib.mjs';

const [name = '勞動統計示範', ...files] = process.argv.slice(2);
if (!files.length) {
  console.error('請指定要上傳的 PDF');
  process.exit(1);
}

const { page, shot, step, hold, click, type, finish } = await session('01-upload');

await step('專案列表');
await page.goto(`${base}/app/projects`);
await page.getByRole('button', { name: '新增專案' }).waitFor();
await hold(1500);
await shot('專案列表');

await step('新增專案：名稱與領域');
await click(page.getByRole('button', { name: '新增專案' }));
const dialog = page.getByRole('dialog');
await type(dialog.getByLabel('專案名稱'), name);
await click(dialog.getByLabel('領域'));
await click(page.getByRole('option', { name: '政府統計報告' }));
await step('帶入領域預設議題（可增刪）');
await dialog.getByRole('list', { name: '議題' }).locator('li').first().waitFor();
await hold(2000);
await shot('新增專案-議題');
await click(dialog.getByRole('button', { name: /建立/ }));
await page.waitForURL(/\/app\/projects\/[^/]+\/documents/);
const projectId = page.url().match(/projects\/([^/]+)\/documents/)[1];
await hold(1500);
await shot('空工作區');

await step('工作區的議題：可編輯、可請 AI 建議');
await click(page.getByRole('button', { name: /^議題 \d+/ }));
await page.getByRole('dialog').waitFor();
await hold(2500);
await shot('議題對話框');
await page.keyboard.press('Escape');
await page.getByRole('dialog').waitFor({ state: 'detached' }).catch(() => {});
await hold(800);

await step(`上傳 ${files.length} 份報告`);
await page.locator('input[type="file"]').setInputFiles(files.map((f) => path.resolve(f)));
const list = page.getByRole('region', { name: '文件清單' }).or(page.locator('section[aria-label="文件清單"]'));
await list.locator('button').nth(files.length - 1).waitFor({ timeout: 120000 });
await hold(4000);
await shot('上傳後進度');

await step('看第一份文件的處理流水線');
await click(list.locator('button').first());
await hold(6000);
await shot('處理流水線');
// 多錄一段進度推進
await hold(20000);
await shot('處理中');

const ok = await finish();
console.log(`專案 id：${projectId}`);
process.exitCode = ok ? 0 : 1;
