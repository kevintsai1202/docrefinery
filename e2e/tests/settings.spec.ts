import { expect, test } from '@playwright/test';

/**
 * 設定頁：全域值、專案覆寫、不合法值顯示錯誤、重設、修改紀錄與還原；唯讀資訊的金鑰遮罩。
 * 直接打真實 API（設定只存資料庫，不呼叫雲端）。結束時把動過的設定重設，避免影響其他測試。
 */

const KEY = 'search.min-hits';

test('設定頁：全域、專案覆寫、錯誤提示、紀錄與還原', async ({ page, request }) => {
  const name = `e2e 設定 ${Date.now()}`;
  const project = await (await request.post('/api/v1/projects', { data: { name, domain: 'gov-statistics' } })).json();
  try {
    await page.goto('/settings/index.html');
    await expect(page.locator('#status')).toContainText('已載入');
    await page.getByLabel('修改者').fill('e2e 測試');

    // 唯讀資訊：金鑰只顯示遮罩後的值或「未設定」，不出現完整密碼欄位
    const readOnly = page.locator('#readOnly');
    await expect(readOnly).toContainText('LLM（API_KEY）');
    await expect(readOnly).not.toContainText('password=');

    // 全域：改「足夠筆數」為 4
    const row = page.locator(`tr[data-key="${KEY}"]`);
    await row.getByRole('textbox').fill('4');
    await row.getByRole('button', { name: '儲存' }).click();
    await expect(row.locator('.source')).toHaveText('全域');
    await expect(page.locator('#status')).toContainText('已儲存');

    // 不合法的值：顯示錯誤，不改變
    await row.getByRole('textbox').fill('999');
    await row.getByRole('button', { name: '儲存' }).click();
    await expect(page.locator('#status')).toContainText('須介於');
    await expect(row.locator('.source')).toHaveText('全域');

    // 專案覆寫：切到專案，改成 2 → 來源顯示「專案」；只能全域的設定不能改
    await page.getByLabel('套用範圍').selectOption(project.id);
    await expect(row.getByRole('textbox')).toHaveValue('4');
    await row.getByRole('textbox').fill('2');
    await row.getByRole('button', { name: '儲存' }).click();
    await expect(row.locator('.source')).toHaveText('專案');
    await expect(page.locator('tr[data-key="chunk.max-chars"]').getByRole('button', { name: '儲存' })).toBeDisabled();

    // 重設專案覆寫 → 回到全域 4
    await row.getByRole('button', { name: '重設' }).click();
    await expect(row.locator('.source')).toHaveText('全域');
    await expect(row.getByRole('textbox')).toHaveValue('4');

    // 修改紀錄：還原第一筆全域修改（舊值是預設）→ 回到預設
    await page.getByLabel('套用範圍').selectOption('');
    const history = page.locator('#history li', { hasText: KEY });
    await expect(history.first()).toContainText('e2e 測試');
    await history.last().getByRole('button', { name: '還原' }).click();
    await expect(row.locator('.source')).toHaveText('預設');
    await page.screenshot({ path: '../logs/e2e-settings.png', fullPage: true });
  } finally {
    await request.delete(`/api/v1/settings/${KEY}?projectId=${project.id}`);
    await request.delete(`/api/v1/settings/${KEY}`);
  }
});
