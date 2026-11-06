import { expect, test, type Page } from '@playwright/test';

/**
 * 檢視工具：本機檔案／貼上內容（不需要已解析的文件）。
 * 驗證 Markdown、HTML（含合併儲存格表格）的呈現，以及惡意內容不會執行。
 */

/** 取得沙盒 iframe 的內容定位器。 */
const frame = (page: Page) => page.frameLocator('#docFrame');

/** 透過「貼上內容」對話框顯示文字。 */
async function paste(page: Page, text: string, type: 'auto' | 'md' | 'html' = 'auto') {
  await page.getByRole('button', { name: '貼上內容' }).click();
  await page.locator('#pasteText').fill(text);
  await page.locator('#pasteType').selectOption(type);
  await page.getByRole('button', { name: '顯示' }).click();
}

test.beforeEach(async ({ page }) => {
  await page.goto('/viewer/index.html');
  await expect(page.locator('#status')).toContainText('開啟檔案');
});

test('貼上 Markdown：標題、分頁、表格與目錄', async ({ page }) => {
  await paste(page, [
    '<!-- page 1 -->', '', '# 調查結果', '', '內文段落。', '',
    '| 項目 | 114年 |', '| --- | --- |', '| 人數 | 799 |', '',
    '<!-- page 2 -->', '', '## 名詞解釋', '', '- 非典型工作者',
  ].join('\n'));

  await expect(frame(page).locator('h1')).toHaveText('調查結果');
  await expect(frame(page).locator('.page-break')).toHaveCount(2);
  await expect(frame(page).locator('.table-wrap table td').last()).toHaveText('799');
  await expect(page.locator('#toc a.page')).toHaveText(['第 1 頁', '第 2 頁']);
  await expect(page.locator('#toc a.h1')).toHaveText('調查結果');

  // 原始碼切換
  await page.getByRole('button', { name: '原始碼' }).click();
  await expect(page.locator('#rawView')).toContainText('| 項目 | 114年 |');
  await page.getByRole('button', { name: '預覽' }).click();
  await expect(page.locator('#docFrame')).toBeVisible();
});

test('Markdown 內嵌 HTML 表格（合併儲存格）照樣呈現', async ({ page }) => {
  await paste(page, [
    '**表2**', '',
    '<table>',
    '<tr><th rowspan="2">項目</th><th colspan="2">年別</th></tr>',
    '<tr><th>113年</th><th>114年</th></tr>',
    '<tr><td>人數</td><td>11 580</td><td>11 635</td></tr>',
    '</table>',
  ].join('\n'), 'md');

  await expect(frame(page).locator('th[rowspan="2"]')).toHaveText('項目');
  await expect(frame(page).locator('th[colspan="2"]')).toHaveText('年別');
  await expect(frame(page).locator('td').last()).toHaveText('11 635');
});

test('開啟本機 HTML 檔', async ({ page }) => {
  await page.locator('#fileInput').setInputFiles({
    name: 'report.html',
    mimeType: 'text/html',
    buffer: Buffer.from('<html><body><h2>HTML 報告</h2><p>段落<b>粗體</b></p></body></html>', 'utf-8'),
  });

  await expect(page.locator('#docTitle')).toHaveText('report.html');
  await expect(frame(page).locator('h2')).toHaveText('HTML 報告');
  await expect(frame(page).locator('b')).toHaveText('粗體');
  await expect(page.locator('#meta')).toContainText('HTML');
});

test('惡意內容：腳本與事件屬性不執行、不殘留', async ({ page }) => {
  await paste(page, [
    '<h1>測試</h1>',
    '<img src="x" onerror="window.top.__xss = 1">',
    '<script>window.top.__xss = 2</script>',
    '<a href="javascript:window.top.__xss = 3">連結</a>',
    '<iframe src="https://example.com"></iframe>',
    '<p style="position:fixed;top:0">樣式</p>',
  ].join('\n'), 'html');

  await expect(frame(page).locator('h1')).toHaveText('測試');
  await page.waitForTimeout(500);
  expect(await page.evaluate(() => (window as unknown as { __xss?: number }).__xss)).toBeUndefined();
  const inner = frame(page).locator('body');
  await expect(inner.locator('script')).toHaveCount(0);
  await expect(inner.locator('iframe')).toHaveCount(0);
  await expect(inner.locator('[onerror]')).toHaveCount(0);
  await expect(inner.locator('[style]')).toHaveCount(0);
  const href = await inner.locator('a').getAttribute('href');
  expect(href ?? '').not.toContain('javascript:');
  // 沙盒不得允許腳本
  await expect(page.locator('#docFrame')).toHaveAttribute('sandbox', /allow-same-origin/);
  expect(await page.locator('#docFrame').getAttribute('sandbox')).not.toContain('allow-scripts');
});

test('載入檢視工具不產生 404（含 source map 等附屬資源）', async ({ page }) => {
  const missing: string[] = [];
  page.on('response', (res) => {
    if (res.status() === 404) missing.push(res.url());
  });
  // 開發者工具開著時瀏覽器才會抓 source map；這裡直接檢查 vendor 檔不再引用 .map
  for (const file of ['vendor/marked-18.1.3.umd.js', 'vendor/purify-3.4.17.min.js']) {
    const body = await (await page.request.get(`/viewer/${file}`)).text();
    expect(body, file).not.toContain('sourceMappingURL');
  }
  await page.reload();
  await paste(page, '# 標題');
  await expect(frame(page).locator('h1')).toHaveText('標題');
  expect(missing).toEqual([]);
});

test('不合法的 doc 參數顯示錯誤', async ({ page }) => {
  await page.goto('/viewer/index.html?doc=../../etc');
  await expect(page.locator('#status')).toHaveClass(/error/);
});
