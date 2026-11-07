import { expect, test } from '@playwright/test';

/**
 * 專案設定頁的「待審」區：列出歸到「其他」或低信心的切塊，人工改判或確認後從清單移除。
 * 待審清單與改判 API 以 page.route 攔截（需要已歸類的文件才會有資料，要真實 Jev）；
 * 後端行為由 ClassifyFlowIT 驗證，這裡驗證畫面送出的內容與互動。
 */

const DOC = '11111111-1111-1111-1111-111111111111';
const REVIEW = [
  {
    documentId: DOC, sourceName: '勞動統計.pdf', chunkId: 'c1', ordinal: 0, kind: 'TEXT', pageFrom: 2,
    headingPath: ['二、失業者尋職'], content: '失業者尋職期間平均 20 週。', topic: '其他', aiTopic: '其他',
    confidence: 0.7, needsReview: true, reviewedBy: null, reviewedAt: null,
  },
  {
    documentId: DOC, sourceName: '勞動統計.pdf', chunkId: 'c2', ordinal: 1, kind: 'TABLE', pageFrom: 3,
    headingPath: [], content: '| 項目 | 人數 |', topic: '交通', aiTopic: '交通',
    confidence: 0.4, needsReview: true, reviewedBy: null, reviewedAt: null,
  },
];

test('待審：改判一筆、確認一筆後清單清空', async ({ page, request }) => {
  // 建立有議題的專案（真實 API），待審與改判則攔截
  const name = `e2e 待審 ${Date.now()}`;
  const project = await (await request.post('/api/v1/projects', { data: { name, domain: 'gov-statistics' } })).json();
  await request.put(`/api/v1/projects/${project.id}/topics`, {
    data: [{ name: '交通', source: 'AI' }, { name: '就業與勞動', source: 'USER' }],
  });
  await page.route(`**/api/v1/projects/${project.id}/review`, (route) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(REVIEW) }));
  const sent: { url: string; body: unknown }[] = [];
  await page.route(`**/api/v1/documents/${DOC}/topics/*`, async (route) => {
    const body = route.request().postDataJSON();
    sent.push({ url: route.request().url(), body });
    await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ...REVIEW[0], ...body }) });
  });

  await page.goto('/projects/index.html');
  await page.getByRole('button', { name }).click();
  await expect(page.locator('#reviewList li')).toHaveCount(2);
  await expect(page.locator('#reviewList li').first()).toContainText('勞動統計.pdf');
  await expect(page.locator('#reviewList li').first()).toContainText('第 2 頁');
  await expect(page.locator('#reviewList li').first()).toContainText('AI：其他（0.70）');

  await page.getByLabel('覆核者').fill('王小明');
  // 第一筆改判為「就業與勞動」
  await page.getByLabel('切塊 c1 的議題').selectOption('就業與勞動');
  await page.getByRole('button', { name: '確認 c1' }).click();
  await expect(page.locator('#reviewList li')).toHaveCount(1);
  // 第二筆維持 AI 原判，直接確認
  await page.getByRole('button', { name: '確認 c2' }).click();
  await expect(page.locator('#reviewList li')).toHaveCount(0);
  await expect(page.locator('#reviewEmpty')).toBeVisible();

  expect(sent.map((s) => s.url.split('/').pop())).toEqual(['c1', 'c2']);
  expect(sent[0].body).toEqual({ topic: '就業與勞動', reviewer: '王小明' });
  expect(sent[1].body).toEqual({ topic: '交通', reviewer: '王小明' });
  await page.screenshot({ path: '../logs/e2e-review.png', fullPage: true });
});
