import { expect, test } from '@playwright/test';

/**
 * 專案設定頁：選領域建立專案 → 取 AI 建議議題 → 取消勾選一個、補充一個 → 儲存，並以 API 確認存檔內容。
 * AI 建議以 page.route 攔截回固定內容（不呼叫 LLM、結果確定）；真實 LLM 呼叫由 llm 模組的 ProvidersLiveTest 驗證。
 */

const SUGGESTIONS = {
  topics: [
    { name: '交通', description: '道路、捷運、公車與交通事故' },
    { name: '長期照顧', description: '長照服務、據點與照顧人力' },
    { name: '教育', description: '學生數、學校與師資' },
  ],
};

test('建立專案、勾選 AI 建議並補充議題後儲存', async ({ page, request }) => {
  await page.route('**/api/v1/projects/*/topic-suggestions', (route) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(SUGGESTIONS) }));
  const name = `e2e 專案 ${Date.now()}`;

  await page.goto('/projects/index.html');
  await expect(page.locator('#status')).toContainText('選擇專案或建立新專案');
  await page.locator('#newName').fill(name);
  await page.getByLabel('領域').selectOption('gov-statistics');
  await expect(page.locator('#domainDesc')).toContainText('統計');
  await page.getByRole('button', { name: '建立專案' }).click();
  await expect(page.locator('#projectTitle')).toHaveText(name);

  await page.getByRole('button', { name: '取得 AI 建議議題' }).click();
  await expect(page.locator('#topicList li')).toHaveCount(3);
  await expect(page.locator('#topicCount')).toHaveText('已勾選 3 個');

  // 不要「教育」，補充「社會住宅」
  await page.getByLabel('使用議題 教育').uncheck();
  await page.getByLabel('補充議題名稱').fill('社會住宅');
  await page.getByLabel('補充議題說明').fill('社宅興建與租金補貼');
  await page.getByRole('button', { name: '加入' }).click();
  await expect(page.locator('#topicCount')).toHaveText('已勾選 3 個');

  await page.getByRole('button', { name: '儲存議題' }).click();
  await expect(page.locator('#status')).toContainText('已儲存 3 個議題');
  await page.screenshot({ path: '../logs/e2e-projects.png', fullPage: true });

  // 以 API 確認存檔內容與順序、來源
  const projects = await (await request.get('/api/v1/projects')).json();
  const created = projects.find((p: { name: string }) => p.name === name);
  expect(created.domain).toBe('gov-statistics');
  expect(created.topics.map((t: { name: string; source: string }) => `${t.name}/${t.source}`))
    .toEqual(['交通/AI', '長期照顧/AI', '社會住宅/USER']);

  // 重新載入後，已存的議題仍在且為勾選
  await page.reload();
  await page.getByRole('button', { name }).click();
  await expect(page.locator('#topicCount')).toHaveText('已勾選 3 個');
});
