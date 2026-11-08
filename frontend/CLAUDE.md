# frontend — 新版前端（React）

## 責任與邊界

- 放：管理介面（專案、上傳與進度、切塊瀏覽、向量空間、設定）與查詢介面（流水線動態、反問、圖文報告）的 React 程式。規劃見 `docs/plans/2026-11-09-UI重構.md`。
- 不放：業務邏輯與資料驗證（在後端）、直接呼叫外部 AI（一律經後端 API）。
- 建置輸出到 `api/src/main/resources/static/app/`，由 Spring Boot 在 `/app/` 提供。**那個目錄是產生的，不要手改**；改這裡再重建。
- 舊頁面（`static/projects`、`static/settings`、`static/viewer`）在新版涵蓋功能後才移除。

## 版本（2026-11-09 由 npm 安裝時決定）

React 19.3、Vite 8.3、TypeScript 7.0、three 0.187＋@react-three/fiber 9＋drei 10、echarts、@json-render/core＋react 0.22、zod、Tailwind CSS 4.3（`@tailwindcss/vite`，CSS-first，沒有 tailwind.config）、shadcn/ui（radix-nova 預設，元件在 `src/components/ui/`，以 `npx shadcn@latest add <名稱>` 加入）、framer-motion 14、TanStack Query 5、react-router 8、lucide-react、Vitest 5 + Testing Library。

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
| `/app/projects` | 專案卡片（點了進工作區）；「新增專案」對話框（名稱＋領域） | `pages/ProjectsPage.tsx` |
| `/app/projects/:id` | 專案工作區：標頭切換專案，分頁「文件／向量空間／查詢」；各分頁用 `useCurrentProject`（路徑 id 優先，其次 `?project=`） | `pages/ProjectWorkspace.tsx` |
| `…/:id/documents` | 拖放上傳；文件進度條；選文件看 8 步處理流水線，點「切塊與向量索引」瀏覽切塊；文件標題旁「向量」到向量空間並聚焦該文件 | `features/documents/` |
| `…/:id/vectors` | 專案切塊的 3D 點雲（UMAP，依文件上色），`?doc=` 聚焦一份文件（其他變淡、座標不變），點選後右側顯示切塊內容與 k 近鄰；`?chunk=` 可分享 | `features/vectors/`（react-three-fiber） |
| `…/:id/query` | 查詢流水線每步明細動畫；反問用選項卡片；結果是圖文報告＋關聯資料；點引用先看來源內容（切塊、表格、圖片或送進回答的文字），最後才是開原檔；`?run=` 可分享 | `features/query/`、`report/` |
| `/app/documents`、`/vectors`、`/query` | 舊網址，帶 `?project=` 時轉到工作區對應分頁 | `App.tsx` `LegacyRedirect` |
| `/app/settings` | 5 大類＋金鑰與模型；檢索策略與問題類型對應用表單（`StrategyEditor`，可切回 JSON，存檔保留表單不認得的欄位）；開關、下拉、滑桿即時儲存，數字文字雙擊編輯，清單用標籤；全域／專案範圍切換、還原、儲存後可復原 | `features/settings/` |

圖譜、稽核暫時連到舊版頁面。較重的頁面（查詢、向量空間）以 `React.lazy` 延後載入。

## 圖文報告（json-render）

- 元件目錄在 `src/report/catalog.ts`（Report、Section、Paragraph、KeyFigures、Chart、DataTable、Figure、Callout），實作在 `registry.tsx`，圖表用 ECharts 重新製圖（`ChartView.tsx`，自己包 echarts，不用 echarts-for-react：它的預設匯出在 Vite 下會變成物件）。
- **改目錄要同步三處**：`catalog.ts`、後端驗證 `api/agent/ReportSpec.java`、元件說明 `npx tsx scripts/catalog-prompt.ts`（寫到 `api/src/main/resources/prompts/report-catalog.txt`）。
- 只取 json-render `catalog.prompt()` 的元件清單段：它的通用規則要求「放入逼真的範例資料」，與數字只能照抄衝突，輸出格式改由後端提示自訂（flat spec JSON）。
- 渲染要包 `JSONUIProvider`（只包 StateProvider 會因缺 VisibilityProvider 出錯）；渲染失敗退回文字回答。

## 慣例與陷阱

- 路徑別名 `@/` → `src/`。TypeScript 7 已移除 `baseUrl`，只用 `paths`。
- 後端 SSE 是**具名事件**（時間軸 `timeline`、查詢 `run`、結束 `done`），`EventSource.onmessage` 收不到；用 `src/hooks/useEventStream.ts`（逐一 addEventListener，收到 done 關閉）。
- `vite.config.ts` 從 `vitest/config` 匯入 `defineConfig`（才認得 `test` 區塊）。
- 動畫用 `animate` 不用 `whileInView`：整頁截圖與列印不會捲動，沒進入視窗的內容會一直透明。
- `spring-boot:run` 讀 `api/target/classes`；只改前端時 `npm run build` 後要把 `static/app` 複製到 `target/classes/static/app`（或重跑 `mvn -pl api install`），VS Code Java 外掛有時會刪掉 target 裡的檔案。
- 測試未開 vitest globals，`src/test/setup.ts` 手動在每個測試後 `cleanup()`，否則前一個測試的 DOM 會殘留。
- 共用元件：`Pipeline`（步驟流水線，執行中有脈動與流動光點）、`ExpandableCard`（預設收合、高度動畫）、`StatBadge`、`EmptyState`；shadcn 的 `Sheet` 當側邊抽屜。
