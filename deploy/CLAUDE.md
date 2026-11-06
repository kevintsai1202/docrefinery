# deploy — 本機環境指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)。本目錄不是 Maven 模組，只放 docker-compose 與環境設定。

## 內容

| 檔案 | 用途 |
| --- | --- |
| `docker-compose.yml` | 服務定義：docling-serve（CPU 版）、PostgreSQL + pgvector；MinerU 區塊已註解 |
| `.env` | 可調整值：對外埠、docling-serve 同步等待上限、DB 名稱與帳密（僅本機開發用） |

## 調整設定

- **埠號與帳密只改 `.env`**，不要改 `docker-compose.yml`。compose 中的 `${變數:-預設值}` 只在 `.env` 缺漏時生效。
- compose 從「第一個 `-f` 檔案所在目錄」讀 `.env`，所以在專案根目錄執行 `docker compose -f deploy/docker-compose.yml ...` 會讀到 `deploy/.env`。
- 優先順序：殼層環境變數 > `.env` > compose 內預設值。臨時改埠可用 `$env:POSTGRES_HOST_PORT = '6543'`。
- 改完確認實際生效值，再重建容器：

```powershell
docker compose -f deploy/docker-compose.yml config
docker compose -f deploy/docker-compose.yml up -d
```

- 連動設定：
  - `DOCLING_HOST_PORT` 改了，adapters 整合測試的 `DOCLING_URL` 要跟著改。
  - `DOCLING_MAX_SYNC_WAIT`（秒）要小於 `DoclingSettings.readTimeout`（預設 15 分鐘），否則客戶端會先逾時。
- 正式環境的帳密不寫在 `.env`，改用機密管理。

## 服務

### docling-serve（主力解析引擎）

- 映像 `ghcr.io/docling-project/docling-serve-cpu:latest`，本機實際佔用約 7.6 GB。2026-11-06 實測版本 1.38.2。
- 健康檢查：`Invoke-RestMethod http://localhost:5001/health`；版本：`/version`。
- 啟動後首次轉換需載入模型，會比後續慢。
- 同步端點預設只等 120 秒，已用 `DOCLING_MAX_SYNC_WAIT=600` 放寬；CPU 版每頁約 25～42 秒，長文件請用頁範圍分批或改用非同步端點（尚未實作）。

### PostgreSQL + pgvector（M2 起使用）

- 映像 `pgvector/pgvector:pg17`，資料存在具名 volume `pgdata`。
- 本機 5432 已被其他專案的 `postgres-vector-db` 容器占用，預設對外 5433。

### MinerU（暫不串接）

- 需要 NVIDIA GPU（vLLM VLM 後端），本機只有 Intel Arc 內顯，無法執行。
- 目前只維護 adapter 與單元測試（見 [../adapters/CLAUDE.md](../adapters/CLAUDE.md)）；compose 區塊保留註解，附有 GPU 主機的建置指令。

## 注意

- C:、D: 剩餘空間各約 20 GB（2026-11-06），拉新映像前先確認空間。
- 容器操作前先 `docker ps` 確認沒有埠衝突。
