/**
 * 影片素材：RAG 處理動畫（查詢 7 關、文件處理 8 關）。只讀既有紀錄，不送新查詢、不上傳。
 *
 * 產出（DEMO_OUT，預設 ../logs/demo）：
 *   09-anim-query.webm         查詢完整重播（理解 → 策略 → 檢索 → 擴展 → 關聯 → 整理 → 報告）
 *   10-anim-doc.webm           文件處理完整重播（上傳 → 解析 → 切塊向量 → 摘要 → 歸類 → 議題摘要 → 表格 → 對齊）
 *   clip-query-<序>-<關卡>.webm 單關片段：點該關，場景動畫播完（可另行剪輯組合）
 *   clip-doc-<序>-<關卡>.webm
 *   以及每段的關鍵畫面 png
 *
 * 用法（PowerShell 7，於 e2e 目錄）：
 *   node scripts/demo/03-animations.mjs <專案 id>
 * 環境變數見 lib.mjs（DOCREFINERY_URL、DEMO_OUT、DEMO_CAPTION、DEMO_DARK）。
 */
import { base, session } from './lib.mjs';

const project = process.argv[2];
if (!project) throw new Error('請給專案 id');
const ws = `${base}/app/projects/${encodeURIComponent(project)}`;

/** 進查詢分頁並打開最近一筆查詢，等到可重播。 */
async function openQuery(page) {
  await page.goto(`${ws}/query`);
  await page.getByRole('complementary', { name: '最近的查詢' }).getByRole('button').first().click();
  await page.getByRole('button', { name: '重播過程' }).waitFor({ timeout: 30000 });
}

/** 進文件分頁並打開第一份文件，等到可重播。 */
async function openDoc(page) {
  await page.goto(`${ws}/documents`);
  await page.locator('main button:has(svg.lucide-file-text)').first().click();
  await page.getByRole('button', { name: '重播處理過程' }).waitFor({ timeout: 30000 });
}

/** 關卡名稱（依畫面順序）。 */
async function laneLabels(page) {
  return page.locator('[aria-label="處理流程"] li button span[title]').evaluateAll((els) => els.map((e) => e.getAttribute('title')));
}

/** 動畫層捲到畫面中央，關卡與舞台都入鏡。 */
async function frame(page) {
  await page.getByLabel('處理流程').scrollIntoViewIfNeeded();
  await page.evaluate(() => {
    const el = document.querySelector('[aria-label="處理流程"]');
    const top = el.getBoundingClientRect().top + window.scrollY - 140;
    window.scrollTo({ top, behavior: 'instant' });
  });
}

/** 完整重播：按重播，等每一關跑完（約 3 秒一關）再多停一下看結果。 */
async function fullReplay(name, open, button, title) {
  const s = await session(name);
  await open(s.page);
  await frame(s.page);
  await s.step(title);
  await s.hold(1200);
  await s.click(s.page.getByRole('button', { name: button }));
  let n = 0;
  while (await s.page.getByRole('button', { name: '停止重播' }).count()) {
    await s.hold(3000);
    n += 1;
    await s.shot(`第${n}格`);
    if (n > 12) break;
  }
  await s.hold(2500);
  return s.finish();
}

/** 單關片段：每關一支影片，點該關後停留讓場景動畫播完。 */
async function clips(prefix, open) {
  const probe = await session(`${prefix}-_probe`);
  await open(probe.page);
  const labels = await laneLabels(probe.page);
  await probe.finish();
  let ok = true;
  for (const [i, label] of labels.entries()) {
    const s = await session(`${prefix}-${String(i + 1).padStart(2, '0')}-${label.replace(/[\\/:*?"<>|×]/g, '')}`);
    await open(s.page);
    await frame(s.page);
    await s.step(label);
    await s.hold(800);
    await s.click(s.page.getByRole('button', { name: new RegExp(label) }).first());
    await s.hold(1800);
    await s.shot('場景');
    await s.hold(2500);
    ok = (await s.finish()) && ok;
  }
  return ok;
}

const results = [
  await fullReplay('09-anim-query', openQuery, '重播過程', 'RAG 查詢過程：七個關卡'),
  await fullReplay('10-anim-doc', openDoc, '重播處理過程', '文件處理過程：從 PDF 到資料庫'),
  await clips('clip-query', openQuery),
  await clips('clip-doc', openDoc),
];
console.log(results.every(Boolean) ? '全部完成，沒有頁面錯誤' : '有頁面錯誤，見上方');
