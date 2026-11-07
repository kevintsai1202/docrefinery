import { expect, test, type APIRequestContext } from '@playwright/test';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/**
 * 檢視工具：已解析的文件。上傳 samples/raw/p16-17.pdf（樣本報告第 16–17 頁），等解析完成後開啟預覽。
 * 同一份檔案第二次起命中解析快取，幾乎立即完成；結構版本升級後第一次會重新解析（CPU 約 45 秒）。
 */

const SAMPLE = resolve(__dirname, '../../samples/raw/p16-17.pdf');

/** 上傳並等到 PARSED，回傳 documentId。 */
async function uploadAndWait(request: APIRequestContext): Promise<string> {
  const upload = await request.post('/api/v1/documents', {
    multipart: {
      file: { name: 'p16-17.pdf', mimeType: 'application/pdf', buffer: readFileSync(SAMPLE) },
    },
  });
  // 首次上傳 202；同專案已有同一檔案時回 200 與既有文件（重複檔案不上傳）
  expect([200, 202]).toContain(upload.status());
  // 上傳當下就有文件 id；解析進度看任務
  const body = await upload.json();
  const documentId: string = body.documentId;
  let task = body.task;
  const deadline = Date.now() + 5 * 60 * 1000;
  while (task.status !== 'PARSED') {
    expect(task.status, `解析失敗：${task.lastError}`).not.toBe('FAILED');
    expect(Date.now(), '等待解析逾時').toBeLessThan(deadline);
    await new Promise((r) => setTimeout(r, 3000));
    task = await (await request.get(`/api/v1/tasks/${task.id}`)).json();
  }
  return documentId;
}

test('開啟已解析文件：分頁、表格、圖片、目錄、解析問題列', async ({ page, request }) => {
  test.skip(!existsSync(SAMPLE), `找不到樣本 ${SAMPLE}（見 samples/README.md）`);
  const documentId = await uploadAndWait(request);

  // /preview 轉到檢視工具
  await page.goto(`/api/v1/documents/${documentId}/preview`);
  await expect(page).toHaveURL(new RegExp(`/viewer/index.html\\?doc=${documentId}$`));

  const frame = page.frameLocator('#docFrame');
  await expect(page.locator('#docTitle')).toHaveText('p16-17.pdf');
  await expect(page.locator('#meta')).toContainText('docling-serve');
  await expect(frame.locator('.page-break')).toHaveCount(2);

  // 第 1 頁（原第 16 頁）表 1
  await expect(frame.locator('strong', { hasText: '表1' })).toBeVisible();
  await expect(frame.locator('.table-wrap table')).toHaveCount(1);
  await expect(frame.locator('td', { hasText: '11 635' })).toBeVisible();

  // 第 2 頁（原第 17 頁）圖表：圖片載入成功、圖說在、圖內標籤文字不再散成段落
  const img = frame.locator('img').first();
  await img.scrollIntoViewIfNeeded();
  await expect.poll(() => img.evaluate((el: HTMLImageElement) => el.complete && el.naturalWidth)).toBeGreaterThan(0);
  await expect(frame.locator('p > em', { hasText: '圖1 失業者曾遇就業機會卻未接受之主要原因' })).toBeVisible();
  await expect(frame.locator('p', { hasText: /^65\.10%$/ })).toHaveCount(0);

  // 目錄
  await expect(page.locator('#toc a.page')).toHaveText(['第 1 頁', '第 2 頁']);
  await page.locator('#toc a.page').nth(1).click();

  // 圖片放大
  await img.click();
  await expect(page.locator('#lightbox')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.locator('#lightbox')).toBeHidden();

  // 原始 Markdown
  await page.getByRole('button', { name: '原始碼' }).click();
  await expect(page.locator('#rawView')).toContainText('<!-- page 1 -->');
  await page.getByRole('button', { name: '預覽' }).click();

  await page.screenshot({ path: resolve(__dirname, '../../logs/viewer-document.png'), fullPage: false });
  await frame.locator('.page-break').nth(1).scrollIntoViewIfNeeded();
  await page.screenshot({ path: resolve(__dirname, '../../logs/viewer-document-p2.png'), fullPage: false });
});
