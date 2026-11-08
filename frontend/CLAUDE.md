# frontend — 新版前端（React）

## 責任與邊界

- 放：管理介面（專案、上傳與進度、切塊瀏覽、向量空間、設定）與查詢介面（流水線動態、反問、圖文報告）的 React 程式。規劃見 `docs/plans/2026-11-09-UI重構.md`。
- 不放：業務邏輯與資料驗證（在後端）、直接呼叫外部 AI（一律經後端 API）。
- 建置輸出到 `api/src/main/resources/static/app/`，由 Spring Boot 在 `/app/` 提供。**那個目錄是產生的，不要手改**；改這裡再重建。
- 舊頁面（`static/projects`、`static/settings`、`static/viewer`）在新版涵蓋功能後才移除。

## 版本（2026-11-09 由 npm 安裝時決定）

React 19.3、Vite 8.3、TypeScript 7.0、Tailwind CSS 4.3（`@tailwindcss/vite`，CSS-first，沒有 tailwind.config）、shadcn/ui（radix-nova 預設，元件在 `src/components/ui/`，以 `npx shadcn@latest add <名稱>` 加入）、framer-motion 14、TanStack Query 5、react-router 8、lucide-react、Vitest 5 + Testing Library。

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

## 慣例與陷阱

- 路徑別名 `@/` → `src/`。TypeScript 7 已移除 `baseUrl`，只用 `paths`。
- 後端 SSE 是**具名事件**（時間軸 `timeline`、查詢 `run`、結束 `done`），`EventSource.onmessage` 收不到；用 `src/hooks/useEventStream.ts`（逐一 addEventListener，收到 done 關閉）。
- `vite.config.ts` 從 `vitest/config` 匯入 `defineConfig`（才認得 `test` 區塊）。
- 測試未開 vitest globals，`src/test/setup.ts` 手動在每個測試後 `cleanup()`，否則前一個測試的 DOM 會殘留。
- 共用元件：`Pipeline`（步驟流水線，執行中有脈動與流動光點）、`ExpandableCard`（預設收合、高度動畫）、`StatBadge`、`EmptyState`；shadcn 的 `Sheet` 當側邊抽屜。
