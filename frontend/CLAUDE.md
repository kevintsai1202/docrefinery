# frontend — 新版前端（React）

## 責任與邊界

- 放：管理介面（專案、上傳與進度、切塊瀏覽、向量空間、設定）與查詢介面（流水線動態、反問、圖文報告）的 React 程式。規劃見 `docs/plans/2026-11-09-UI重構.md`。
- 不放：業務邏輯與資料驗證（在後端）、直接呼叫外部 AI（一律經後端 API）。
- 建置輸出到 `api/src/main/resources/static/app/`，由 Spring Boot 在 `/app/` 提供。**那個目錄是產生的，不要手改**；改這裡再重建。
- 舊頁面（`static/projects`、`static/settings`、`static/viewer`）在新版涵蓋功能後才移除。

## 版本（2026-11-09 由 npm 安裝時決定）

React 19.3、Vite 8.3、TypeScript 7.0、three 0.187＋@react-three/fiber 9＋drei 10、d3-force-3d 3.0.6（MIT，圖譜排版）、echarts、@json-render/core＋react 0.22、zod、Tailwind CSS 4.3（`@tailwindcss/vite`，CSS-first，沒有 tailwind.config）、shadcn/ui（radix-nova 預設，元件在 `src/components/ui/`，以 `npx shadcn@latest add <名稱>` 加入）、framer-motion 14、TanStack Query 5、react-router 8、lucide-react、Vitest 5 + Testing Library。

## 指令（PowerShell 7，於專案根目錄）

```powershell
cd frontend
npm install                                   # 第一次
npm run dev                                   # 開發：http://localhost:5173/app/，/api 代理到 8090（應用需執行中）
npm test 2>&1 | Tee-Object -FilePath ../logs/frontend-test.log      # 單元測試
npm run build 2>&1 | Tee-Object -FilePath ../logs/frontend-build.log # 型別檢查＋建置到 api 靜態目錄
cd ..
# 瀏覽器端（應用執行中）：cd e2e; node scripts/app-shell.mjs ../logs/app-shell
```

## 決定與理由

- **建置輸出提交進版控**：Maven 建置不跑 npm（`mvn -pl api install` 很常跑，加 frontend-maven-plugin 會每次多跑前端建置）。改前端後要手動 `npm run build` 再提交。之後若要 CI 自動建置再改用 frontend-maven-plugin。
- **前端路由用 BrowserRouter（basename `/app`）**：後端 `FrontendConfig` 對 `/app/**` 找不到檔案且沒有副檔名時回 `index.html`，重新整理深層連結不會 404；缺少的 js 等檔案仍回 404。
- **主題**：不沿用舊頁面配色，改用 shadcn 的 CSS 變數，主色靛藍（`--primary`，淺色 oklch(0.51 0.2 277)、深色 oklch(0.68 0.16 277)）；深淺色以 `<html class="dark">` 切換，選擇記在 localStorage。字型 Geist＋繁中後備（Noto Sans TC、微軟正黑體、蘋方）。
- **CSP 只在建置時加**（`vite.config.ts` 的 `cspOnBuild`）：開發伺服器會注入行內腳本，加了會擋掉熱更新。`style-src` 允許 `'unsafe-inline'`（動畫套件以 style 屬性設定位置）。

## 頁面（2026-11-09）

| 路徑 | 內容 | 主要檔案 |
| --- | --- | --- |
| `/app/projects` | 專案卡片（點了進工作區）；「新增專案」對話框（名稱＋領域＋議題：選領域後帶入預設議題，可增刪） | `pages/ProjectsPage.tsx`、`features/topics/` |
| `/app/ask`（首頁） | 詢問（主功能，左側導覽第一項）：網址沒帶 `?project=` 時只顯示專案卡片、沒有輸入框（`ProjectPicker`）；選了才是查詢頁，空白時列出由議題產生的範例問題（`exampleQuestions`，aria-label「可以這樣問」，不要叫「範例問題」——`getByLabel('問題')` 會同時比對到） | `pages/AskPage.tsx` |
| `/app/projects/:id` | 專案工作區：標頭切換專案、「議題 N」按鈕（編輯議題、AI 建議，儲存後後端重新歸類），分頁「文件／向量空間／查詢／圖譜／稽核」；各分頁用 `useCurrentProject`（路徑 id 優先，其次 `?project=`） | `pages/ProjectWorkspace.tsx` |
| `…/:id/documents` | 拖放上傳；文件進度條；文件卡上是分段迷你進度（執行中那段有流光）；選文件看 8 關橫向處理動畫（`DocFlow`：每關白話說明＋依實際數量的方塊——頁面亮起、區塊縮成向量點、摘要打勾、表格拆成列），已完成的可「重播處理過程」；點「切塊與向量索引」瀏覽切塊；文件標題旁「向量」到向量空間並聚焦該文件 | `features/documents/` |
| `…/:id/vectors` | 專案切塊的 3D 點雲（UMAP，依文件上色），`?doc=` 聚焦一份文件（其他變淡、座標不變），點選後右側顯示切塊內容與 k 近鄰；`?chunk=` 可分享 | `features/vectors/`（react-three-fiber） |
| `…/:id/query` | RAG 過程是 7 關橫向動畫（`QueryFlow`：每關一句白話說明，用 steps 裡的實際資料——區塊依分數飛入、被篩掉的劃線淡出、文件卡飛入、事實與圖譜連線、碎片匯聚成段落、長條長出），結束後可「重播過程」（`replayView` 把紀錄還原成第 k 格，與即時同一套邏輯；擴展來源與檢索同一後端步驟，重播時另給一格）；反問用選項卡片；結果是圖文報告＋關聯資料；點引用先看來源內容（切塊、表格、圖片或送進回答的文字），最後才是開原檔；`?run=` 可分享 | `features/query/`、`report/` |
| `…/:id/graph` | 圖譜 3D 力導向圖；上方列出專案議題，點了聚焦（議題＋文件＋子項突顯，其他變淡），右側依種類列子項可勾選查數值；種類開關旁「只看」按鈕；切換只在前端過濾、座標固定（`layoutGraph` pinned），不重新抓資料、不重播散開動畫（`d3-force-3d` 排版、固定亂數種子，react-three-fiber 繪製，依種類上色、連線越多越大）；種類開關（表格預設關）、搜尋節點並加入圖中、點節點看內容與相連節點、勾選地區／指標／年度後「查數值」、重建圖譜 | `features/graph/`、`lib/insight.ts` |
| `…/:id/audit` | 稽核：表內加總一致性（狀態篩選、每頁 50 筆分頁（後端一次回全部，前端切頁）、展開細項、原因判斷、確認錯誤／排除／改回待覆核、立即重跑）與跨表數值差異 | `features/audit/`、`lib/insight.ts` |
| `/app/documents`、`/vectors`、`/query`、`/graph`、`/audit` | 舊網址與左側導覽的圖譜、稽核：轉到工作區對應分頁（`?project=` 優先，否則記住的或第一個專案） | `App.tsx` `LegacyRedirect` |
| `/app/settings` | 5 大類＋金鑰與模型；檢索策略與問題類型對應用表單（`StrategyEditor`，可切回 JSON，存檔保留表單不認得的欄位）；開關、下拉、滑桿即時儲存，數字文字雙擊編輯，清單用標籤；全域／專案範圍切換、還原、儲存後可復原 | `features/settings/` |

較重的頁面（查詢、向量空間、圖譜、稽核）以 `React.lazy` 延後載入。e2e：`e2e/scripts/insight-tabs.mjs`（圖譜與稽核分頁）、`e2e/scripts/flow-anim.mjs`（重播查詢與文件處理動畫並逐格截圖）。開發伺服器可設 `$env:API_TARGET='https://docrefinery.aibidding.tw'` 代理到線上資料。

## 圖文報告（json-render）

- 元件目錄在 `src/report/catalog.ts`（Report、Section、Paragraph、KeyFigures、Chart、DataTable、Figure、Callout），實作在 `registry.tsx`，圖表用 ECharts 重新製圖（`ChartView.tsx`，自己包 echarts，不用 echarts-for-react：它的預設匯出在 Vite 下會變成物件）。
- **改目錄要同步三處**：`catalog.ts`、後端驗證 `api/agent/ReportSpec.java`、元件說明 `npx tsx scripts/catalog-prompt.ts`（寫到 `api/src/main/resources/prompts/report-catalog.txt`）。
- 只取 json-render `catalog.prompt()` 的元件清單段：它的通用規則要求「放入逼真的範例資料」，與數字只能照抄衝突，輸出格式改由後端提示自訂（flat spec JSON）。
- 渲染要包 `JSONUIProvider`（只包 StateProvider 會因缺 VisibilityProvider 出錯）；渲染失敗退回文字回答。

## 慣例與陷阱

- 路徑別名 `@/` → `src/`。TypeScript 7 已移除 `baseUrl`，只用 `paths`。
- **部署後舊分頁白畫面**：舊 index 延後載入的頁面檔名已換掉而 404，React.lazy 失敗整頁空白。`main.tsx` 監聽 `vite:preloadError` 自動重整一次（10 秒防護）；e2e `scripts/settings-nav.mjs` 模擬（要對建置成品跑，開發伺服器沒有分檔）。
- 後端 SSE 是**具名事件**（時間軸 `timeline`、查詢 `run`、結束 `done`），`EventSource.onmessage` 收不到；用 `src/hooks/useEventStream.ts`（逐一 addEventListener，收到 done 關閉）。
- `vite.config.ts` 從 `vitest/config` 匯入 `defineConfig`（才認得 `test` 區塊）。
- 動畫用 `animate` 不用 `whileInView`：整頁截圖與列印不會捲動，沒進入視窗的內容會一直透明。
- `spring-boot:run` 讀 `api/target/classes`；只改前端時 `npm run build` 後要把 `static/app` 複製到 `target/classes/static/app`（或重跑 `mvn -pl api install`），VS Code Java 外掛有時會刪掉 target 裡的檔案。
- 測試未開 vitest globals，`src/test/setup.ts` 手動在每個測試後 `cleanup()`，否則前一個測試的 DOM 會殘留。
- `LegacyRedirect` 不可用 `useCurrentProject`：它會補寫 `?project=` 到網址，與轉址互相卡住（停在 `/app/graph?project=`）。
- d3-force-3d 沒附型別，宣告在 `src/types/d3-force-3d.d.ts`（只含用到的部分）。
- 具象場景 `components/pipeline/scenes.tsx`（文件 8 關＋檢索點雲）、`queryScenes.tsx`（理解、策略、擴展、關聯、整理、報告）：由宣傳影片 `docs/video/promo/template.html` 移植，viewBox 480×220 配合舞台左欄；**顏色只用 CSS 變數**（`index.css` 的 `--scene-accent/warn/ok/alt/bad` 日夜各一組，加 `--primary`、`--card`、`--border`、`--muted-foreground`），不寫死色碼；framer-motion 不能在 var() 間補間，顏色不做動畫。數字用真實資料（counts、問題、命中、文件名、引用數），沒有的畫示意形狀。焦點關卡的 `scene` 顯示在全寬舞台。
- **跑完收成完成列**（2026-11-09）：`FlowLanes` 的 `collapsed`／`doneLabel`／`onExpand`／`actions`；收起時同一組 `ol/li/button` 縮成一行小標籤（e2e 選擇器不變）、舞台收掉、上方 `role=status` 完成列。查詢 `shouldCollapse`（結束、沒重播、沒點關卡）；文件 `docCollapsed`（沒有進行中、沒重播、沒點關卡），文件頁的 `picked`（下方明細）與 `userPicked`（點過就不自動收起）分開。親眼看著跑完時先停留 2 秒（`hooks/useHold`）再收起，查詢才自動捲到結果；打開舊紀錄不停留。e2e `flow-anim.mjs` 支援 `DOCREFINERY_DARK=1`，高度檢查只在重播期間。
- **報告元件 24 種**（2026-11-10，`report/catalog.ts` 是唯一來源）：新增 Columns、Slide、Divider、Highlights、Quote、Steps、Footnote、Delta、Gauge、Ranking、Progress、Heatmap、RegionMap（22 縣市方格，`normalizeRegion` 台→臺）、Comparison、Timeline、SourceList；Chart 加 area／combo（雙軸）／waterfall。版面類（Columns、Slide、Divider、Footnote、SourceList）只給樣板用，LLM 看不到（`LLM_TYPES`、`llmCatalog`）。衍生值（增減、比例、累計）由畫面算，元件只收原始數值。改 catalog 後跑 `npx tsx scripts/catalog-prompt.ts`：產生 LLM 說明 `report-catalog.txt` 與後端驗證規則 `report-catalog.json`（`RULES`：text／numbers 路徑／source／enums／llm）。新元件畫面在 `report/extraComponents.tsx`，`ReportContext` 在 `report/reportContext.ts`。
- **舞台三欄＝資料流向**（2026-11-10）：場景（在做什麼）→ 步驟旁白（怎麼做的）→ 實際資料（做出什麼）。`FlowLane.narration`／`source` 由 `Narration` 呈現：旁白句子帶真實數量，執行中依時間一句句往下（解說節奏，不是後端進度），完成全勾；`source` 是「承接」哪一關的成果，依實際資料流向（文件 `docSource`：表格入庫承接解析；查詢 `laneSource`：往前找最近有成果的關卡）。旁白只講有發生的事（`docNarration`、`laneNarration`，沒資料時查詢用 `PENDING_NARRATION`）。實際資料用 `LiveList`（id 要穩定，輪詢時只有新項目進場）：文件來自後端 `GET /documents/{id}/samples`（`stageSamples`，處理中每 3 秒輪詢；API 失敗就只畫數量方塊），查詢來自 steps 的 `laneDetails`。舞台高度仍固定 288（e2e 檢查）。
- 共用元件：`FlowLanes`（橫向關卡：焦點關卡放寬展開說明與資料、執行中有掃描光、背景 canvas 向量粒子；維持 aria-label「處理流程」、li data-state、aria-current 給 e2e 用）、`useReplay`（重播計時）、`Pipeline`（舊的節點流水線，目前只剩 `StepState` 型別被引用）、`ExpandableCard`（預設收合、高度動畫）、`StatBadge`、`EmptyState`；shadcn 的 `Sheet` 當側邊抽屜。

## 投影片與沉浸式長頁（2026-11-10）

- 同一份報告 JSON：`src/report/slides.ts` 的 `toSlides` 切頁（標題頁；根下 Slide、Section 各一頁；零散元素合成一頁），`pageAt` 依步數只留前幾個子元素（頁內逐一出現，不需要 JSON 標 reveal）。
- `SlideDeck.tsx` portal 到 body；`ReportEnv.mode`（slides／immersive）讓 Section、Slide 不畫卡片外框。鍵盤：←→／空白鍵翻頁、Home／End、F 全螢幕、P 列印（body 加 `deck-printing`，index.css 的 print 規則只印投影片）、Esc 關閉。
- jsdom 沒有 IntersectionObserver：長頁的測試要 `vi.stubGlobal`。e2e：`e2e/scripts/slides.mjs <專案> <查詢>`（打開既有查詢，不花 LLM 費用）。
- 多份產出：`features/query/Renditions.tsx`（RenditionTabs 分頁＋加產一份、TemplatePicker 也用在提問框的「輸出樣式」）。投影片／長頁按鈕播放目前分頁的版面。
