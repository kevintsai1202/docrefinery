/**
 * 影片素材錄製的共用工具：開錄影的瀏覽器、關鍵畫面截圖、操作前的醒目框、慢速輸入、可選的字幕條。
 *
 * 環境變數：
 *   DOCREFINERY_URL  目標網址（預設 https://docrefinery.aibidding.tw）
 *   DEMO_OUT         輸出目錄（預設 ../logs/demo）
 *   DEMO_CAPTION=1   在畫面上方顯示步驟字幕（預設不顯示，後製再加）
 *   DEMO_DARK=1      深色主題
 */
import { mkdirSync, renameSync } from 'node:fs';
import path from 'node:path';
import { chromium } from '@playwright/test';

export const base = process.env.DOCREFINERY_URL ?? 'https://docrefinery.aibidding.tw';
export const out = path.resolve(process.env.DEMO_OUT ?? '../logs/demo');
/** 影片與截圖解析度（1080p，YouTube 用）。 */
const SIZE = { width: 1920, height: 1080 };

/**
 * 開啟錄影工作階段。回傳 page 與 shot()／step()／finish() 等工具。
 * @param {string} name 影片檔名（不含副檔名），例如 01-upload
 */
export async function session(name) {
  mkdirSync(out, { recursive: true });
  const browser = await chromium.launch();
  const context = await browser.newContext({
    viewport: SIZE,
    deviceScaleFactor: 1,
    recordVideo: { dir: path.join(out, '_raw'), size: SIZE },
    colorScheme: process.env.DEMO_DARK === '1' ? 'dark' : 'light',
    locale: 'zh-TW',
  });
  const page = await context.newPage();
  const problems = [];
  page.on('pageerror', (e) => problems.push(`頁面錯誤：${e.message}`));
  let shotNo = 0;

  /** 關鍵畫面截圖：<影片名>-<序號>-<說明>.png。 */
  async function shot(label) {
    shotNo += 1;
    const file = path.join(out, `${name}-${String(shotNo).padStart(2, '0')}-${label}.png`);
    await page.screenshot({ path: file });
    console.log(`  截圖 ${path.basename(file)}`);
  }

  /** 步驟：印出說明、（可選）顯示字幕。 */
  async function step(title) {
    console.log(`▶ ${title}`);
    if (process.env.DEMO_CAPTION !== '1') return;
    await page.evaluate((t) => {
      let el = document.getElementById('__demo_caption');
      if (!el) {
        el = document.createElement('div');
        el.id = '__demo_caption';
        el.style.cssText =
          'position:fixed;top:16px;left:50%;transform:translateX(-50%);z-index:99999;padding:10px 22px;border-radius:999px;' +
          'background:rgba(79,70,229,.92);color:#fff;font:600 22px/1.3 system-ui,sans-serif;box-shadow:0 8px 24px rgba(0,0,0,.25);pointer-events:none';
        document.body.appendChild(el);
      }
      el.textContent = t;
    }, title).catch(() => {});
  }

  /** 讓觀眾看清楚：停留毫秒數。 */
  const hold = (ms = 1500) => page.waitForTimeout(ms);

  /** 操作前在元素外框畫醒目框（約 0.9 秒），再執行。 */
  async function spot(locator) {
    await locator.scrollIntoViewIfNeeded().catch(() => {});
    await locator
      .evaluate((el) => {
        const r = el.getBoundingClientRect();
        const box = document.createElement('div');
        box.style.cssText =
          `position:fixed;left:${r.left - 6}px;top:${r.top - 6}px;width:${r.width + 12}px;height:${r.height + 12}px;` +
          'border:3px solid #f59e0b;border-radius:12px;z-index:99998;pointer-events:none;box-shadow:0 0 0 6px rgba(245,158,11,.25);transition:opacity .4s';
        document.body.appendChild(box);
        setTimeout(() => (box.style.opacity = '0'), 900);
        setTimeout(() => box.remove(), 1400);
      })
      .catch(() => {});
    await page.waitForTimeout(900);
  }

  /** 醒目框後點擊。 */
  async function click(locator) {
    await spot(locator);
    await locator.click();
  }

  /** 慢速輸入（看得出打字）。 */
  async function type(locator, text) {
    await spot(locator);
    await locator.click();
    await locator.pressSequentially(text, { delay: 90 });
  }

  /** 結束：關閉並把影片改名為 <影片名>.webm；回傳是否有頁面錯誤。 */
  async function finish() {
    const video = page.video();
    await context.close();
    await browser.close();
    if (video) {
      const raw = await video.path();
      const dest = path.join(out, `${name}.webm`);
      renameSync(raw, dest);
      console.log(`影片：${dest}`);
    }
    if (problems.length) console.log(`頁面錯誤：\n${problems.join('\n')}`);
    return problems.length === 0;
  }

  return { page, shot, step, hold, spot, click, type, finish };
}
