/**
 * 影片素材 02～08：文件處理完成後的功能導覽，每段一支影片＋關鍵畫面截圖（1080p）。
 *   02-documents  文件：各文件處理流水線、逐階段成果、切塊瀏覽（表格完整格子、圖片原圖）
 *   03-vectors    向量空間：3D 點雲自轉、聚焦單一文件、搜尋切塊、點選看內容與最相近切塊（連線）、放大檢視
 *   04-query      查詢：流水線每步明細（命中區塊、擴展、補資料）、反問、圖文報告（AI 生成圖表、關鍵數字、表格）、引用來源
 *   05-graph      圖譜：3D 力導向圖、種類開關、搜尋節點、節點內容與相連、勾選後查數值
 *   06-audit      稽核：表內加總一致性、狀態篩選、展開細項、分頁、跨表差異
 *   07-settings   設定：分類、檢索策略表單
 *   08-dark       深色主題快速巡覽
 * 各段獨立執行，一段失敗不影響其他段（失敗會印出原因並截圖）。
 *
 * 用法（PowerShell 7，於 e2e 目錄）：
 *   node scripts/demo/02-tour.mjs <專案 id> [段落,…] ["查詢問題"]
 *   例：node scripts/demo/02-tour.mjs 209e5be2-… 03-vectors,05-graph
 */
import { base, session } from './lib.mjs';

const [projectId, only, questionArg] = process.argv.slice(2);
if (!projectId) {
  console.error('請指定專案 id');
  process.exit(1);
}
const ws = `${base}/app/projects/${projectId}`;
const question = questionArg ?? '比較 112 年與 113 年勞工對整體工作的滿意情形，各滿意程度的比例有什麼變化？請用圖表呈現';

/** 在 3D 畫布上以滾輪分段放大（看得出鏡頭推近）。 */
async function zoomIn(page, canvas, steps = 6) {
  const box = await canvas.boundingBox();
  if (!box) return;
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
  for (let i = 0; i < steps; i++) {
    await page.mouse.wheel(0, -120);
    await page.waitForTimeout(180);
  }
}

/** 切塊清單依章節分組收合：沒有看得到的切塊時先展開第一組，再點第一個切塊。 */
async function openFirstChunk(detail, click) {
  const item = detail.locator('ul li button').first();
  if (!(await item.isVisible().catch(() => false))) {
    await click(detail.getByRole('button', { name: /塊・p\./ }).first());
    await detail.page().waitForTimeout(800);
  }
  await click(detail.locator('ul li button').first());
}

/** 各段落。 */
const SECTIONS = {
  /** 文件與處理流水線、切塊瀏覽。 */
  async '02-documents'({ page, shot, step, hold, click }) {
    await step('文件清單與處理流水線');
    await page.goto(`${ws}/documents`);
    const list = page.locator('section[aria-label="文件清單"]');
    await list.locator('button').first().waitFor();
    await hold(2500);
    await shot('文件清單');
    const n = await list.locator('button').count();
    for (let i = 0; i < Math.min(n, 2); i++) {
      await click(list.locator('button').nth(i));
      await hold(2000);
    }
    await step('重播處理過程：解析 → 切塊轉向量 → 摘要 → 歸類 → 表格入庫 → 對齊');
    await click(page.getByRole('button', { name: '重播處理過程' }));
    while (await page.getByRole('button', { name: '停止重播' }).count()) await hold(1000);
    await shot('重播完成');
    await step('逐階段成果：解析、章節摘要、表格入庫');
    const detail = page.locator('section[aria-label="處理明細"]');
    for (const label of ['解析', '章節與文件摘要', '報告×議題摘要', '表格入庫', '表格歸類與維度對齊']) {
      const btn = detail.getByRole('button', { name: new RegExp(label) }).first();
      if (await btn.count()) {
        await click(btn);
        await hold(2500);
        await shot(`階段-${label.replace(/[×與]/g, '')}`);
      }
    }
    await step('切塊瀏覽：表格（完整格子）');
    await click(detail.getByRole('button', { name: /切塊與向量/ }).first());
    await hold(1500);
    const filter = page.getByRole('toolbar', { name: '依種類篩選' });
    await click(filter.getByRole('button', { name: /^.*表格 \d+/ }));
    await hold(1200);
    await openFirstChunk(detail, click);
    await page.locator('[aria-label^="表格"]').first().waitFor({ timeout: 15000 }).catch(() => {});
    await hold(3500);
    await shot('表格切塊');
    await page.keyboard.press('Escape');
    // 側欄關閉動畫期間頁面其他部分是 aria-hidden，等它關完再找按鈕
    await page.getByRole('dialog').waitFor({ state: 'detached', timeout: 5000 }).catch(() => {});
    await hold(800);
    await step('切塊瀏覽：圖片（原圖，統計圖）');
    // 換到有統計圖的文件（青年就業報告的圖7）
    const chartDoc = list.locator('button').filter({ hasText: 'youth-employment' }).first();
    if (await chartDoc.count()) {
      await click(chartDoc);
      await hold(1500);
      await click(detail.getByRole('button', { name: /切塊與向量/ }).first());
      await hold(1200);
    }
    const img = filter.getByRole('button', { name: /圖片 \d+/ });
    if (await img.count()) {
      await click(img);
      await hold(1200);
      // 統計圖在「圖7 …」那一組（另一組是著作權頁的 QR 碼）：展開該組再點
      const chartGroup = detail.getByRole('button', { name: /圖\d+.*塊・p\./ }).first();
      if (await chartGroup.count()) {
        await click(chartGroup);
        await hold(800);
        await click(chartGroup.locator('xpath=..').locator('ul li button').first());
      } else {
        await openFirstChunk(detail, click);
      }
      await page.locator('figure img').first().waitFor({ timeout: 15000 }).catch(() => {});
      await hold(3500);
      await shot('圖片切塊');
      await page.keyboard.press('Escape');
    }
    await hold(1000);
  },

  /** 向量空間 3D。 */
  async '03-vectors'({ page, shot, step, hold, click, type }) {
    await step('向量空間：所有切塊的 3D 分布（依文件上色）');
    // 右側面板設窄，讓 3D 畫面佔大部分（面板寬度記在 localStorage）
    await page.addInitScript(() => localStorage.setItem('docrefinery.vectorPanel', '560'));
    await page.goto(`${ws}/vectors`);
    await page.locator('canvas').first().waitFor({ timeout: 30000 });
    await hold(3000); // 進場散開
    // 向量點雲預設鏡頭已完整，不放大
    await hold(4000); // 自轉
    await shot('點雲全景');
    await step('聚焦單一文件');
    const focus = page.getByTitle('聚焦這份文件');
    if (await focus.count()) {
      await click(focus.first());
      await hold(4000);
      await shot('聚焦文件');
      await click(focus.first());
      await hold(1500);
    }
    await step('搜尋切塊並選取：內容與最相近切塊');
    await type(page.getByLabel('搜尋切塊'), '工時');
    await hold(1200);
    const hit = page.getByLabel('搜尋切塊').locator('xpath=ancestor::div[1]/following-sibling::*').locator('button').first();
    const anyHit = (await hit.count()) ? hit : page.locator('button:has-text("p.")').first();
    await click(anyHit);
    await hold(3000);
    await shot('切塊內容');
    await click(page.getByRole('tab', { name: /最相近/ }));
    await hold(4000);
    await shot('最相近連線');
    await step('從近鄰跳到下一個切塊');
    const nb = page.getByRole('list', { name: '最相近的切塊' }).getByRole('button').nth(1);
    if (await nb.count()) {
      await click(nb);
      await hold(3500);
      await shot('跳到近鄰');
    }
    await click(page.getByRole('button', { name: '放大檢視' }));
    await hold(3000);
    await shot('放大檢視');
    await page.keyboard.press('Escape');
    await hold(1000);
  },

  /** 查詢：流水線與圖文報告（AI 生成圖表）。 */
  async '04-query'({ page, shot, step, hold, click, type }) {
    await step('提問');
    await page.goto(`${ws}/query`);
    await type(page.getByLabel('問題'), question);
    await hold(800);
    await click(page.getByRole('button', { name: '查詢' }));
    await step('查詢流水線：分析 → 檢索 → 擴展 → 補資料 → 彙整');
    // 反問：選第一個選項
    const deadline = Date.now() + 6 * 60 * 1000;
    let shotsTaken = 0;
    while (Date.now() < deadline) {
      if (await page.getByRole('region', { name: '結果' }).or(page.locator('section[aria-label="結果"]')).count()) break;
      const clarify = page.locator('[aria-label="需要補充條件"]');
      if (await clarify.count()) {
        await hold(2500);
        await shot('反問');
        await click(clarify.getByRole('radio').first());
        await hold(1000);
      }
      if (shotsTaken < 3) {
        await hold(5000);
        await shot(`流水線進行-${++shotsTaken}`);
      } else {
        await hold(3000);
      }
      if (await page.getByText(/查詢失敗/).count()) throw new Error('查詢失敗');
    }
    const result = page.locator('section[aria-label="結果"]');
    await result.waitFor({ timeout: 10000 });
    await step('重播 RAG 過程：每一關的資料怎麼被找出、篩選、重組');
    await page.getByLabel('處理流程').scrollIntoViewIfNeeded();
    await click(page.getByRole('button', { name: '重播過程' }));
    while (await page.getByRole('button', { name: '停止重播' }).count()) await hold(1000);
    await shot('重播完成');
    await step('逐步明細：理解問題、命中的區塊、擴展來源、關聯資料（表格事實＋圖譜）、圖文報告');
    const pipeline = page.locator('section').filter({ has: page.locator('[aria-label="檢索流程"]') }).first();
    for (const label of ['理解問題', '檢索區塊', '擴展來源', '關聯資料', '圖文報告']) {
      const b = page.getByRole('button', { name: new RegExp(label) }).first();
      if (await b.count()) {
        await click(b);
        await hold(2500);
        await shot(`步驟-${label}`);
      }
    }
    void pipeline;
    await step('圖文報告：AI 依引用資料重新製圖');
    await result.scrollIntoViewIfNeeded();
    await hold(3000);
    await shot('報告開頭');
    const chart = result.locator('canvas').first();
    if (await chart.count()) {
      await chart.scrollIntoViewIfNeeded();
      await hold(1500);
      await chart.hover({ position: { x: 200, y: 120 } }).catch(() => {});
      await hold(2500);
      await shot('AI-生成圖表');
    }
    await page.mouse.wheel(0, 700);
    await hold(2500);
    await shot('報告內容');
    await step('點引用：先看來源內容（表格、圖片）');
    const cite = result.locator('[aria-label^="來源"]').first();
    if (await cite.count()) {
      await click(cite);
      await hold(3500);
      await shot('引用來源');
      await page.keyboard.press('Escape');
    }
    const related = page.locator('[aria-label="關聯資料"]');
    if (await related.count()) {
      await related.scrollIntoViewIfNeeded();
      await hold(2500);
      await shot('關聯資料');
    }
    await hold(1500);
  },

  /** 圖譜 3D。 */
  async '05-graph'({ page, shot, step, hold, click, type }) {
    await step('圖譜：文件、議題、指標、地區、年度的關聯');
    await page.goto(`${ws}/graph`);
    await page.waitForFunction(() => document.querySelector('[data-testid="graph-canvas"] canvas'), null, { timeout: 30000 });
    await hold(3000);
    await zoomIn(page, page.locator('[data-testid="graph-canvas"] canvas'));
    await hold(4000);
    await shot('圖譜全景');
    await step('點議題：聚焦議題與相關文件，右側列出子項');
    const topicChips = page.getByRole('group', { name: '專案議題' }).getByRole('button');
    if (await topicChips.count()) {
      await click(topicChips.first());
      await hold(4000);
      await shot('議題聚焦');
      await step('只看指標，再顯示全部（位置不變、不重新散開）');
      await click(page.getByRole('button', { name: '只看指標' }));
      await hold(3000);
      await shot('只看指標');
      await click(page.getByRole('button', { name: '顯示全部' }));
      await hold(2000);
      await click(topicChips.first());
      await hold(1500);
    }
    await step('打開表格節點');
    await click(page.getByRole('group', { name: '節點種類' }).getByRole('button', { name: '表格', exact: true }));
    await hold(5000);
    await shot('含表格節點');
    await click(page.getByRole('group', { name: '節點種類' }).getByRole('button', { name: '表格', exact: true }));
    await hold(2500);
    await step('搜尋指標節點，看各年數值與相連節點');
    // 示範用數值多、跨年度的指標（勞工生活調查 112／113 年都有的滿意度）
    for (const kw of (process.env.DEMO_GRAPH_KEYWORDS ?? '很滿意,工時,工資').split(',')) {
      await page.getByLabel('搜尋節點').fill('');
      await type(page.getByLabel('搜尋節點'), kw);
      await click(page.getByRole('button', { name: '搜尋', exact: true }));
      const results = page.getByRole('list', { name: '搜尋結果' });
      await results.waitFor({ timeout: 15000 });
      const exact = results.getByRole('button', { name: `指標：${kw}`, exact: true });
      const first = (await exact.count()) ? exact : results.getByRole('button').filter({ hasText: '指標' }).first();
      if (await first.count()) {
        await click(first);
        break;
      }
    }
    const aside = page.getByRole('complementary', { name: '節點內容' });
    await aside.locator('h3').waitFor({ timeout: 15000 });
    await hold(4000);
    await shot('指標節點');
    await step('勾選指標與年度，查數值');
    const pick = aside.getByLabel('加入查數值的選取');
    if (await pick.count()) await click(pick);
    const year = aside.getByRole('button', { name: /^年度：/ }).first();
    if (await year.count()) {
      await click(year);
      await hold(2500);
      await shot('年度節點');
      if (await aside.getByLabel('加入查數值的選取').count()) await click(aside.getByLabel('加入查數值的選取'));
    }
    await click(page.getByRole('button', { name: '查數值', exact: true }));
    await hold(3000);
    await page.mouse.wheel(0, 600);
    await hold(2500);
    await shot('查數值結果');
    await hold(1000);
  },

  /** 稽核。 */
  async '06-audit'({ page, shot, step, hold, click }) {
    await step('稽核：合計 ≠ 細項加總，Jev 判斷原因');
    await page.goto(`${ws}/audit`);
    await page.getByRole('heading', { name: '表內加總一致性' }).waitFor();
    await hold(3000);
    await shot('待覆核');
    const group = page.getByRole('group', { name: '狀態篩選' });
    await click(group.getByRole('button', { name: /自動排除/ }));
    await hold(2500);
    await shot('自動排除');
    await click(group.getByRole('button', { name: '全部' }));
    await hold(2500);
    const expand = page.locator('table').first().getByRole('button', { name: /項）/ }).first();
    if (await expand.count()) {
      await click(expand);
      await hold(2500);
      await shot('展開細項');
    }
    const next = page.getByRole('button', { name: '下一頁' });
    if (await next.count()) {
      await click(next);
      await hold(2500);
      await shot('分頁');
    }
    await step('跨表數值差異');
    await page.getByRole('heading', { name: /跨表數值差異/ }).scrollIntoViewIfNeeded();
    await hold(3000);
    await shot('跨表差異');
  },

  /** 設定。 */
  async '07-settings'({ page, shot, step, hold, click }) {
    await step('設定：依類別調整，即時生效');
    await page.goto(`${base}/app/settings?project=${projectId}`);
    const nav = page.getByRole('navigation', { name: '設定分類' }).or(page.locator('[aria-label="設定分類"]'));
    await nav.first().waitFor({ timeout: 15000 });
    await hold(2500);
    await shot('設定總覽');
    const cats = nav.first().getByRole('button');
    const n = await cats.count();
    for (let i = 1; i < Math.min(n, 5); i++) {
      await click(cats.nth(i));
      await hold(2000);
    }
    await shot('設定分類');
  },

  /** 深色主題巡覽。 */
  async '08-dark'({ page, shot, step, hold }) {
    await step('深色主題');
    await page.goto(`${ws}/documents`);
    await page.evaluate(() => {
      localStorage.setItem('docrefinery.theme', 'dark');
      document.documentElement.classList.add('dark');
    });
    for (const tab of ['documents', 'vectors', 'graph', 'query']) {
      await page.goto(`${ws}/${tab}`);
      await page.evaluate(() => document.documentElement.classList.add('dark'));
      await hold(tab === 'vectors' || tab === 'graph' ? 6000 : 3000);
      await shot(`深色-${tab}`);
    }
  },
};

const wanted = only ? only.split(',') : Object.keys(SECTIONS);
let failed = 0;
for (const name of wanted) {
  console.log(`\n=== ${name} ===`);
  const s = await session(name);
  try {
    await SECTIONS[name](s);
  } catch (e) {
    failed++;
    console.log(`✗ ${name} 失敗：${e.message.split('\n')[0]}`);
    await s.shot('失敗').catch(() => {});
  }
  if (!(await s.finish())) failed++;
}
console.log(failed ? `\n${failed} 段有問題` : '\n全部完成');
process.exitCode = failed ? 1 : 0;
